package me.ailinux.workspace;

import android.app.ActivityManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbManager;
import android.os.BatteryManager;
import android.os.Build;
import android.net.Uri;
import java.util.Objects;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import okhttp3.*;
import java.io.IOException;
import java.net.URLEncoder;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class ProtocolClient extends WebSocketListener {
    interface Listener { void onState(String state); void onResumeToken(String token); void onPairCode(String code); }
    static final String VERSION="2.91.4";
    static final String BASE="https://api.ailinux.me";
    private static final String TAG="AILinuxWorkspace";
    private final Context context; private final StateStore state; private final Listener listener;
    private final OkHttpClient http=new OkHttpClient.Builder().pingInterval(25, TimeUnit.SECONDS).retryOnConnectionFailure(true).build();
    private final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor(); private final ExecutorService tools=Executors.newSingleThreadExecutor();
    private volatile WebSocket ws; private volatile String handoffCode=""; private volatile int reconnectAttempt=0; private volatile ScheduledFuture<?> reconnectFuture; private volatile ScheduledFuture<?> handshakeFuture; private volatile ScheduledFuture<?> healthFuture; private volatile boolean protocolConnected=false; private volatile boolean advertisedDeviceControlReady=false; private volatile boolean advertisedHidReady=false; private volatile boolean resumedSocket=false; private volatile long lastInboundAtMs=0L; private final AtomicBoolean stopped=new AtomicBoolean(true); private final AtomicBoolean connecting=new AtomicBoolean(false);
    private volatile SafWorkspace workspace;
    private Uri workspaceTree;
    private String selectedWorkspaceMode = "read_only";
    private final SharePairingLifecycle pairing = new SharePairingLifecycle();
    private final RetryGeneration retryGeneration = new RetryGeneration();
    private volatile long shareRevision;
    private boolean shareAcknowledged;
    private boolean pairedLeaseAcknowledged;
    private int preHandshakeTicketFailures;
    private boolean advertisedDisplayReady;
    private final ShareHealthPolicy shareHealth=new ShareHealthPolicy();
    private final QuestShareStatus questShare=new QuestShareStatus();
    private boolean advertisedQuestAppGrant;
    private boolean isQuest(){return HelperEdition.isQuest(context.getPackageName());}
    private boolean localInputReady(){
        return hidReady()||(state.computerControl()&&DeviceControlService.isReady());
    }
    synchronized String questCapabilitySummary(){
        return questShare.summary(localInputReady())+"\nLocal capabilities: "+capabilities();
    }
    synchronized void refreshQuestCapabilities(){
        if(!isQuest()||stopped.get()||!resumedSocket||!protocolConnected||!pairedLeaseAcknowledged)return;
        // A same-lease reannouncement must not invalidate accepted work.
        // Actual readiness changes still invalidate the previous revision.
        if(questShare.grantsChanged(state.computerControl()&&DeviceControlService.isReady(),hidReady(),displayReady(),QuestAppRuntime.isGranted(context),advertisedDeviceControlReady,advertisedHidReady,advertisedDisplayReady,advertisedQuestAppGrant))shareRevision++;
        shareDirty=true;
        try{applyShareUpdate();}
        catch(Exception e){closeTransport(false);scheduleReconnect("Quest capability update failed");}
    }
    private static java.util.Set<String> capabilitySet(JSONArray caps){
        if(caps==null)return null;
        java.util.Set<String> result=new java.util.TreeSet<>();
        for(int i=0;i<caps.length();i++)result.add(caps.optString(i));
        return result;
    }
    private long shareSentAtMs;
    private boolean shareDirty = true;
    private final ScreenCapture screenCapture;
    private final JSONArray readCaps=new JSONArray().put("workspace_info").put("file_read").put("file_tree").put("code_read").put("code_tree").put("code_search").put("code_grep").put("file_ops");

    ProtocolClient(Context context, Listener listener, ScreenCapture screenCapture){this.context=context.getApplicationContext();this.state=new StateStore(context);this.listener=listener;this.screenCapture=screenCapture;}
    private String clientVersion(){
        try{return context.getPackageManager().getPackageInfo(context.getPackageName(),0).versionName;}
        catch(android.content.pm.PackageManager.NameNotFoundException e){return VERSION;}
    }
    synchronized void startHandoff(String code){
        closeTransport(false);
        pairing.stop();
        handoffCode=code==null?"":code.trim().toUpperCase(Locale.ROOT);
        start();
    }

    synchronized boolean isCreatingId(){return pairing.creationRequested();}

    synchronized void start(){
        stopped.set(false);
        cancelReconnect();
        if(ws!=null || connecting.get()) return;
        connect();
    }

    synchronized void startOrRefresh(){
        if(ws!=null&&!stopped.get()){refreshShare();return;}
        start();
    }

    synchronized void onNetworkAvailable(){
        if(stopped.get()||ws!=null||connecting.get())return;
        reconnectAttempt=0;cancelReconnect();
        listener.onState("Network available · reconnecting");
        connect();
    }

    synchronized void onNetworkLost(){
        if(stopped.get())return;
        closeTransport(false);
        scheduleReconnect("Network lost");
    }

    // Only transport and its queued work are invalidated here. MediaProjection,
    // settings and credentials belong to separate lifetimes.
    private void closeTransport(boolean revokeRemote){
        pairing.invalidateAttempt();
        state.markPairChecking();
        QuestShizukuSupport.setHidTransportReady(false);
        shareRevision++;
        shareAcknowledged=false;
        pairedLeaseAcknowledged=false;
        if(isQuest())questShare.reset();
        shareSentAtMs=0;
        shareDirty=true;
        cancelReconnect();cancelHandshakeWatchdog();cancelHealthWatchdog();
        protocolConnected=false;lastInboundAtMs=0L;connecting.set(false);
        WebSocket old=ws;ws=null;
        if(old!=null){
            if(revokeRemote){
                try{old.send(new JSONObject().put("jsonrpc","2.0").put("method","workspace/revoke").put("params",new JSONObject()).toString());}catch(Exception ignored){}
                old.close(1000,"user disconnect");
            }else old.cancel();
        }
    }

    synchronized void stop(boolean revoke){
        stopped.set(true);
        pairing.stop();
        if(revoke)QuestAppRuntime.revoke();
        closeTransport(revoke);
        if(revoke){handoffCode="";state.clearCredentials();listener.onPairCode("");}
        else if(state.pairGenerationPending())state.markPairUnconfirmed();
        listener.onState("Disconnected");
    }

    synchronized boolean cancelPendingPairing(){
        if(!state.pairGenerationPending())return false;
        // A local cancellation fences outstanding callbacks and preserves any
        // saved credential and MediaProjection. It cannot revoke a ready lease.
        stop(false);
        state.markPairUnconfirmed();
        return true;
    }

    synchronized void startNewPairing(){
        try {
            QuestAppRuntime.rotatePairing(()->stop(true));
            pairing.requestNewId();
            preHandshakeTicketFailures=0;
            state.markPairGenerating();
            start();
        } catch (RuntimeException e) {
            closeTransport(false);
            pairing.stop();
            stopped.set(true);
            state.markPairUnconfirmed();
            BugReporter.log("pairing_start_failed",e.getClass().getSimpleName());
            listener.onState("Could not start pairing · secure storage or local service unavailable");
        }
    }

    private void resumeExistingTransport(){
        if(state.resumeToken().isEmpty())return;
        closeTransport(false);
        start();
    }

    private synchronized void refreshWorkspace(){
        Uri tree=state.tree();
        String mode=state.mode();
        if(Objects.equals(tree,workspaceTree)&&mode.equals(selectedWorkspaceMode)
                &&(tree==null||workspace!=null))return;
        workspace=null;
        workspaceTree=tree;
        selectedWorkspaceMode=mode;
        if(tree!=null){
            try{workspace=new SafWorkspace(context,tree,"write".equals(mode));}
            catch(Exception e){listener.onState("Selected workspace unavailable; other settings retained");}
        }
    }

    synchronized void refreshShare(){
        refreshWorkspace();
        shareRevision++;
        shareDirty=true;
        if(!state.screenObserve()||screenCapture==null||!screenCapture.isVisionActive())
            QuestShizukuSupport.setHidTransportReady(false);
        if(stopped.get())return;
        try{
            applyShareUpdate();
        }catch(Exception e){
            closeTransport(false);
            scheduleReconnect("Share update failed");
        }
    }

    private void applyShareUpdate()throws Exception{
        switch(SharePairingLifecycle.update(protocolConnected&&ws!=null,shareAcknowledged,
                resumedSocket,!state.resumeToken().isEmpty())){
            case REFRESH_EXISTING:sendShare(ws);break;
            case RESUME_EXISTING:resumeExistingTransport();break;
            case DEFER:break;
        }
    }

    private boolean hidReady(){return state.screenObserve()&&screenCapture!=null&&screenCapture.isVisionActive()&&QuestShizukuSupport.hidReady();}
    private boolean displayReady(){return state.screenObserve()&&screenCapture!=null&&screenCapture.isReady();}
    private JSONArray capabilities(){return capabilities(state.computerControl()&&DeviceControlService.isReady(),hidReady(),displayReady());}
    private JSONArray capabilities(boolean inputReady,boolean hidReady,boolean displayReady){JSONArray out=new JSONArray();if(workspace!=null){for(int i=0;i<readCaps.length();i++)out.put(readCaps.optString(i));if("write".equals(selectedWorkspaceMode))out.put("file_edit").put("directory_create").put("workspace_clear").put("code_edit");}if(inputReady)out.put("computer_observe");if(inputReady||hidReady)out.put("computer_input");if(hidReady&&isQuest())out.put("quest_hid_drag");if(QuestControlPolicy.appOpsReady(inputReady,QuestAppRuntime.isGranted(context)))out.put("app_ops");if(displayReady)out.put("computer_screenshot").put("vision_start").put("vision_status").put("vision_observe").put("vision_stop");if(state.clipboardRead())out.put("clipboard_read");if(state.clipboardWrite())out.put("clipboard_write");if(state.resourceAdvertise())out.put("device_info");if(state.remoteCompute())out.put("compute_execute");return out;}
    private String workspaceMode(){return workspace==null?"off":selectedWorkspaceMode;}
    private synchronized SafWorkspace requireWorkspace(java.util.function.BooleanSupplier sessionActive){
        if(!sessionActive.getAsBoolean()||workspace==null||!Objects.equals(state.tree(),workspaceTree)||!state.mode().equals(selectedWorkspaceMode))
            throw new IllegalStateException("Workspace grant changed or is not shared");
        return workspace;
    }
    private JSONObject deviceResources()throws Exception{JSONObject out=new JSONObject().put("platform","android").put("os_version",Build.VERSION.RELEASE).put("model",Build.MODEL).put("arch",Build.SUPPORTED_ABIS.length>0?Build.SUPPORTED_ABIS[0]:System.getProperty("os.arch","")).put("cpu_cores",Runtime.getRuntime().availableProcessors()).put("helper_version",clientVersion()).put("helper_edition",isQuest()?"quest":context.getPackageName().endsWith(".tv")?"tv":"android");if(isQuest())out.put("quest_runtime",QuestAppRuntime.runtimeInfo(context,(state.computerControl()&&DeviceControlService.isReady())||hidReady(),state.computerControl()&&DeviceControlService.isReady(),state.remoteCompute()));ActivityManager manager=(ActivityManager)context.getSystemService(Context.ACTIVITY_SERVICE);if(manager!=null){ActivityManager.MemoryInfo info=new ActivityManager.MemoryInfo();manager.getMemoryInfo(info);out.put("ram_bytes",info.totalMem);}return out;}
    private JSONObject deviceInfo()throws Exception{if(!state.resourceAdvertise())throw new IllegalStateException("device info is not shared");JSONObject out=deviceResources();Intent battery=context.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));if(battery!=null){int level=battery.getIntExtra(BatteryManager.EXTRA_LEVEL,-1),scale=battery.getIntExtra(BatteryManager.EXTRA_SCALE,-1),status=battery.getIntExtra(BatteryManager.EXTRA_STATUS,-1),plugged=battery.getIntExtra(BatteryManager.EXTRA_PLUGGED,0),temperature=battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,Integer.MIN_VALUE),voltage=battery.getIntExtra(BatteryManager.EXTRA_VOLTAGE,-1);JSONObject b=new JSONObject().put("charging",status==BatteryManager.BATTERY_STATUS_CHARGING||status==BatteryManager.BATTERY_STATUS_FULL).put("plugged_usb",(plugged&BatteryManager.BATTERY_PLUGGED_USB)!=0).put("plugged_ac",(plugged&BatteryManager.BATTERY_PLUGGED_AC)!=0).put("plugged_wireless",Build.VERSION.SDK_INT>=17&&(plugged&BatteryManager.BATTERY_PLUGGED_WIRELESS)!=0);if(level>=0&&scale>0)b.put("level_percent",Math.round(level*1000f/scale)/10.0);if(temperature!=Integer.MIN_VALUE)b.put("temperature_c",temperature/10.0);if(voltage>=0)b.put("voltage_mv",voltage);out.put("battery",b);}UsbManager usb=(UsbManager)context.getSystemService(Context.USB_SERVICE);if(usb!=null)out.put("usb_host_devices",usb.getDeviceList().size());if(isQuest())out.put("quest_share_status",questCapabilitySummary());return out;}
    private JSONObject nativeShareProfile(boolean accessibilityControl,boolean hidReady,boolean display)throws Exception{JSONObject resources=new JSONObject().put("advertise",state.resourceAdvertise());if(state.resourceAdvertise())resources.put("inventory",deviceResources());boolean controlRequested=state.computerControl();boolean accessibilityReady=DeviceControlService.isReady();boolean control=accessibilityControl||hidReady;boolean questAppGrant=QuestAppRuntime.isGranted(context);return new JSONObject().put("visibility",state.visibility()).put("clipboard",new JSONObject().put("read",state.clipboardRead()).put("write",state.clipboardWrite())).put("display",new JSONObject().put("observe",display).put("control",control)).put("device",new JSONObject().put("observe",false).put("requested",controlRequested||questAppGrant||hidReady).put("accessibility_ready",accessibilityReady).put("hid_input_ready",hidReady).put("app_control_only",questAppGrant&&!control).put("control",control||questAppGrant)).put("resources",resources).put("compute",new JSONObject().put("remote_requested",state.remoteCompute()).put("runtime","triforce_docker").put("available",state.remoteCompute()).put("ephemeral",true).put("internet","public_only").put("workspace_path","~/workspace"));}
    private synchronized void connect(){
        if(stopped.get()||!connecting.compareAndSet(false,true))return;
        final long attempt=pairing.beginAttempt();
        refreshWorkspace();
        shareAcknowledged=false;shareDirty=true;
        listener.onState("Connecting executor…");
        if(!handoffCode.isEmpty()){openSocket("handoff_code",handoffCode,false);return;}
        String pair=state.pairCode();
        String resume=state.resumeToken();
        if(!pair.isEmpty())state.markPairChecking();
        if(!resume.isEmpty()){
            requestResumeTicket(attempt,resume,pair);
        }else if(!pair.isEmpty()){
            requestSocketTicket(attempt,pair);
        }else if(state.hasStoredCredentials()){
            scheduleReconnect("Saved credential temporarily unavailable");
        }else if(pairing.mayCreate(attempt)){
            createPairTicket(attempt);
        }else{
            connecting.set(false);stopped.set(true);
            if(state.pairGenerationPending())state.markPairUnconfirmed();
            listener.onState("Settings saved · tap Generate new Share ID to pair");
        }
    }

    private boolean currentAttempt(long attempt){
        return !stopped.get()&&pairing.isCurrent(attempt);
    }

    private void retryAttempt(long attempt,String message){
        synchronized(this){if(currentAttempt(attempt))scheduleReconnect(message);}
    }

    private void rejectCredential(String message){
        connecting.set(false);stopped.set(true);pairing.stop();
        state.markPairInvalid();
        listener.onPairCode("");
        listener.onState(message);
    }

    private void handleRejectedTransportCredential(boolean beforeHandshake){
        // The socket ticket itself can expire or land on a different worker.
        // Re-exchange the existing saved credential, never mint a second Join ID.
        boolean canRetry=handoffCode.isEmpty()&&state.hasCredentials()
                &&SharePairingLifecycle.retryTransportTicket(beforeHandshake,preHandshakeTicketFailures);
        closeTransport(false);
        handoffCode="";
        if(canRetry){
            preHandshakeTicketFailures++;
            scheduleReconnect("Transport ticket rejected · verifying existing Share ID");
        }else if(beforeHandshake&&state.hasCredentials()){
            stopped.set(true);pairing.stop();
            state.markPairUnconfirmed();
            listener.onPairCode("");
            listener.onState("Could not verify transport ticket · retry existing share");
        }else rejectCredential("Share ID invalid or expired · tap Generate new Share ID");
    }

    private void requestResumeTicket(final long attempt,String resume,final String pair){
        final RequestBody body;
        try{body=RequestBody.create(new JSONObject().put("resume_token",resume).toString(),MediaType.parse("application/json"));}
        catch(Exception e){retryAttempt(attempt,"Could not prepare resume request");return;}
        http.newCall(new Request.Builder().url(BASE+"/v1/mcp/workspace/resume-ticket").post(body).build()).enqueue(new Callback(){
            public void onFailure(Call c,IOException e){retryAttempt(attempt,"Resume ticket failed");}
            public void onResponse(Call c,Response r)throws IOException{
                try(Response x=r){
                    synchronized(ProtocolClient.this){
                        if(!currentAttempt(attempt))return;
                        if(x.code()==403){
                            state.clearResumeToken();
                            if(!pair.isEmpty()){
                                // Retry the same pending ID, never mint a replacement.
                                requestSocketTicket(attempt,pair);
                            }else rejectCredential("Saved lease expired · tap Generate new Share ID");
                            return;
                        }
                        if(!x.isSuccessful()){retryAttempt(attempt,"Resume rejected: "+x.code());return;}
                        ResponseBody body=x.body();
                        if(body==null){retryAttempt(attempt,"Resume returned no body");return;}
                        JSONObject payload=new JSONObject(body.string());
                        String ticket=payload.optString("socket_ticket",payload.optString("pair_code","")).trim().toUpperCase(Locale.ROOT);
                        if(ticket.isEmpty())retryAttempt(attempt,"Resume returned no ticket");
                        else openSocket("socket_ticket",ticket,true);
                    }
                }catch(Exception e){retryAttempt(attempt,"Resume error");}
            }
        });
    }

    private void createPairTicket(final long attempt){
        if(!pairing.mayCreate(attempt))return;
        listener.onState("Creating one-time workspace Share ID…");
        http.newCall(new Request.Builder().url(BASE+"/v1/mcp/workspace/pair-ticket").post(RequestBody.create(new byte[0],null)).build()).enqueue(new Callback(){
            public void onFailure(Call c,IOException e){retryAttempt(attempt,"Pair ticket failed");}
            public void onResponse(Call c,Response r)throws IOException{
                try(Response x=r){
                    synchronized(ProtocolClient.this){
                        if(!currentAttempt(attempt)||!pairing.mayCreate(attempt))return;
                        if(!x.isSuccessful()){retryAttempt(attempt,"Pair ticket rejected: "+x.code());return;}
                        ResponseBody body=x.body();
                        if(body==null){retryAttempt(attempt,"Pair ticket returned no body");return;}
                        JSONObject payload=new JSONObject(body.string());
                        String code=payload.optString("pair_code","").trim().toUpperCase(Locale.ROOT);
                        String ticket=payload.optString("socket_ticket","").trim().toUpperCase(Locale.ROOT);
                        if(code.isEmpty()){retryAttempt(attempt,"Pair ticket returned no code");return;}
                        state.setPairCode(code);
                        state.recordPairDeadline(payload.optLong("expires_seconds",900L));
                        if(!pairing.acceptNewId(attempt))return;
                        // Ticket issuance is not a registered helper. Keep the
                        // ID in encrypted storage but do not expose it yet.
                        listener.onState("Registering Share ID with TriForce…");
                        if(ticket.isEmpty())requestSocketTicket(attempt,code);
                        else openSocket("socket_ticket",ticket,false);
                    }
                }catch(Exception e){
                    BugReporter.log("pair_ticket_failed",e.getClass().getSimpleName());
                    retryAttempt(attempt,"Could not parse or securely save Share ID ("+e.getClass().getSimpleName()+")");
                }
            }
        });
    }

    private void requestSocketTicket(final long attempt,String pair){
        final RequestBody body;
        try{body=RequestBody.create(new JSONObject().put("pair_code",pair).toString(),MediaType.parse("application/json"));}
        catch(Exception e){retryAttempt(attempt,"Could not prepare socket ticket request");return;}
        http.newCall(new Request.Builder().url(BASE+"/v1/mcp/workspace/socket-ticket").post(body).build()).enqueue(new Callback(){
            public void onFailure(Call c,IOException e){retryAttempt(attempt,"Socket ticket failed");}
            public void onResponse(Call c,Response r)throws IOException{
                try(Response x=r){
                    synchronized(ProtocolClient.this){
                        if(!currentAttempt(attempt))return;
                        if(x.code()==403){state.clearPairCode();rejectCredential("Share ID invalid or expired · tap Generate new Share ID");return;}
                        if(!x.isSuccessful()){retryAttempt(attempt,"Socket ticket rejected: "+x.code());return;}
                        ResponseBody body=x.body();
                        if(body==null){retryAttempt(attempt,"Socket ticket returned no body");return;}
                        String ticket=new JSONObject(body.string()).optString("socket_ticket","").trim().toUpperCase(Locale.ROOT);
                        if(ticket.isEmpty())retryAttempt(attempt,"Socket ticket returned no ticket");
                        else openSocket("socket_ticket",ticket,false);
                    }
                }catch(Exception e){retryAttempt(attempt,"Socket ticket error");}
            }
        });
    }
    private static String enc(String value){try{return URLEncoder.encode(value,"UTF-8").replace("+","%20");}catch(Exception e){throw new IllegalArgumentException("URL encoding failed",e);}}
    private void openSocket(String key,String code,boolean resumed){
        QuestShizukuSupport.setHidTransportReady(false);resumedSocket=resumed;shareAcknowledged=false;pairedLeaseAcknowledged=false;
        String url="wss://api.ailinux.me/v1/mcp/node/connect?mode=workspace&client_version="+enc(clientVersion());
        Request.Builder request=new Request.Builder().url(url).header("X-AILinux-Machine-Id",state.machineId());
        if("handoff_code".equals(key))request.header("X-AILinux-Handoff-Code",code);
        else if("socket_ticket".equals(key))request.header("X-AILinux-Socket-Ticket",code);
        else { connecting.set(false); scheduleReconnect("Unsupported workspace transport credential"); return; }
        WebSocket previous=ws;WebSocket next=http.newWebSocket(request.build(),this);ws=next;if(previous!=null&&previous!=next)previous.cancel();
    }
    @Override public synchronized void onOpen(WebSocket socket,Response response){if(socket!=ws){socket.cancel();return;}connecting.set(false);cancelReconnect();reconnectAttempt=0;protocolConnected=false;lastInboundAtMs=android.os.SystemClock.elapsedRealtime();startHandshakeWatchdog(socket);listener.onState("Transport connected · waiting for protocol handshake");}
    @Override public synchronized void onMessage(WebSocket socket,String text){
        if(socket!=ws||stopped.get())return;
        try{
            JSONObject msg=new JSONObject(text);
            String method=msg.optString("method","");
            long now=android.os.SystemClock.elapsedRealtime();
            // Only a previously acknowledged, still-attached lease may request
            // a new acknowledgement. No message can restore expired consent.
            if(QuestHidLifetime.needsTransportReack(
                    resumedSocket&&protocolConnected&&pairedLeaseAcknowledged,
                    state.screenObserve()&&screenCapture!=null&&screenCapture.isVisionActive(),
                    "workspace/detached".equals(method)||"workspace/revoked".equals(method),
                    now,lastInboundAtMs)){
                QuestShizukuSupport.setHidTransportReady(false);
                shareDirty=true;
            }
            lastInboundAtMs=now;
            QuestShizukuSupport.noteTransportInbound();
            String error=msg.optString("error","");
            if(!error.isEmpty()){
                JSONObject rpcError=msg.optJSONObject("error");
                if(rpcError!=null&&WorkspaceRpcPolicy.nonFatalRequestError(
                        protocolConnected&&shareAcknowledged&&pairedLeaseAcknowledged,
                        msg.optString("jsonrpc",""),msg.has("id")&&!msg.isNull("id"),
                        method,rpcError.optInt("code",0),rpcError.optString("message",""))){
                    BugReporter.log("workspace_rpc_error","code="+rpcError.optInt("code"));
                    return;
                }
                String normalizedError=error.toLowerCase(Locale.ROOT);
                if(normalizedError.contains("workspace credential")||normalizedError.contains("pairing code")){
                    handleRejectedTransportCredential(!protocolConnected);
                }else {
                    closeTransport(false);
                    scheduleReconnect("Server rejected workspace protocol");
                }
                return;
            }
            switch(method){
                case "connected":
                    protocolConnected=true;cancelHandshakeWatchdog();
                    startHealthWatchdog(socket);sendHello(socket);return;
                case "workspace/shared":case "workspace/paired":
                    JSONObject p=msg.optJSONObject("params");
                    boolean waiting=p!=null&&p.optBoolean("waiting_for_session",false);
                    String token=p==null?"":p.optString("resume_token","");
                    if(!SharePairingLifecycle.canAcknowledge(p!=null&&p.optBoolean("ok",false),waiting,
                            state.pairCode(),token,state.resumeToken())){
                        closeTransport(false);
                        scheduleReconnect("Share registration rejected or incomplete · settings retained");
                        return;
                    }
                    if(!token.isEmpty()){
                        if(waiting)state.setResumeToken(token);
                        else state.setResumeCredential(token);
                        listener.onResumeToken(token);
                    }
                    if(waiting)state.markPairReady();
                    else{
                        // A paired acknowledgement consumes the Join ID even if
                        // the server reuses the already persisted resume secret.
                        state.clearPairCode();
                        state.markPairConsumed();
                        handoffCode="";
                    }
                    preHandshakeTicketFailures=0;
                    listener.onPairCode(waiting?state.visiblePairCode():"");
                    shareAcknowledged=true;
                    pairedLeaseAcknowledged=!waiting;
                    if(isQuest()){
                        questShare.acknowledged(resumedSocket&&!waiting,p.optJSONArray("capabilities")==null
                                ?null:capabilitySet(p.optJSONArray("capabilities")));
                        BugReporter.log("quest_share_ack","attached="+(resumedSocket&&!waiting)
                                +" input="+questShare.inputState(localInputReady()));
                    }
                    shareSentAtMs=0;
                    QuestShizukuSupport.setHidTransportReady(resumedSocket&&protocolConnected&&!waiting
                            &&state.screenObserve()&&screenCapture!=null&&screenCapture.isVisionActive());
                    String effectiveMode=p.optString("mode",state.mode());
                    String connectedMessage="Workspace connected · "+effectiveMode;
                    if(workspace!=null&&"write".equals(state.mode())&&!"write".equals(effectiveMode))
                        connectedMessage+=" · write preference saved; this lease remains read-only";
                    listener.onState(waiting?"Share ready · send the one-time Share ID to your AI":connectedMessage+" · Share ID consumed");
                    // The initial one-time socket is not reusable after claim.
                    // Automatically switch to the already-issued durable lease,
                    // retaining the same pending ID, settings and MediaProjection.
                    if(SharePairingLifecycle.shouldResumeAfterAck(resumedSocket,waiting,shareDirty,
                            !state.resumeToken().isEmpty())){
                        resumeExistingTransport();
                    }else if(shareDirty&&resumedSocket){
                        sendShare(socket);
                    }
                    return;
                case "workspace/revoked":
                    if(!isQuest())return;
                    // A server-side revoke is not a request to recreate consent.
                    stop(false);
                    state.setExecutorWanted(false);
                    state.clearCredentials();
                    listener.onState("Quest share revoked · local approval required");
                    return;
                case "workspace/detached":
                    if(isQuest())questShare.reset();
                    pairedLeaseAcknowledged=false;
                    QuestShizukuSupport.setHidTransportReady(false);
                    listener.onState("AI detached · lease retained");return;
                case "ping":
                    socket.send(new JSONObject().put("jsonrpc","2.0").put("method","pong")
                            .put("params",msg.optJSONObject("params")==null?new JSONObject():msg.optJSONObject("params")).toString());
                    return;
                case "tools/call":
                    final long acceptedRevision=shareRevision;
                    final long acceptedQuestGrant=QuestAppRuntime.captureGrant(context);
                    final long acceptedHidGrant=QuestShizukuSupport.captureHidGrant();
                    tools.submit(()->handleToolCall(socket,msg,acceptedQuestGrant,acceptedHidGrant,acceptedRevision));
                    return;
                default:return;
            }
        }catch(Exception e){
            QuestShizukuSupport.setHidTransportReady(false);
            BugReporter.log("protocol_error",e.getClass().getSimpleName());
            closeTransport(false);
            scheduleReconnect("Could not process share acknowledgement ("+e.getClass().getSimpleName()+")");
        }
    }
    private void sendHello(WebSocket socket)throws Exception{
        JSONArray caps=capabilities();
        String mode=workspaceMode();
        String name=workspace==null?"android-device":workspace.info(caps).optString("workspace","android");
        requireQueued(socket,new JSONObject().put("jsonrpc","2.0").put("method","client/info").put("params",new JSONObject().put("client","ailinux-android-workspace").put("platform","Android "+Build.VERSION.RELEASE).put("hostname",Build.MODEL).put("server_version",clientVersion()).put("mode","workspace").put("workspace",name).put("access_mode",mode).put("remote_profile",mode)));
        requireQueued(socket,new JSONObject().put("jsonrpc","2.0").put("method","tools/list").put("params",new JSONObject().put("tools",new JSONArray().put("client_workspace_tool"))));
        sendShare(socket);
    }
    private void requireQueued(WebSocket socket,JSONObject message){
        if(socket!=ws||stopped.get()||!socket.send(message.toString()))
            throw new IllegalStateException("WebSocket share message not queued");
    }
    private void sendShare(WebSocket socket)throws Exception{
        refreshWorkspace();
        boolean access=state.computerControl()&&DeviceControlService.isReady();
        boolean hid=hidReady();
        boolean display=displayReady();
        JSONArray caps=capabilities(access,hid,display);
        String mode=workspaceMode();
        JSONObject nativeProfile=nativeShareProfile(access,hid,display);
        JSONObject resources=new JSONObject().put("workspace",new JSONObject().put("enabled",workspace!=null).put("mode",mode));
        JSONObject params=new JSONObject().put("task","").put("visibility",state.visibility())
                .put("access_mode",mode).put("mode",mode).put("capabilities",caps).put("resources",resources);
        // Preserve the original wire contract for every edition.
        resources.put("native",nativeProfile);
        requireQueued(socket,new JSONObject().put("jsonrpc","2.0").put("method","workspace/share").put("params",params));
        if(isQuest()){
            questShare.sent(capabilitySet(caps),android.os.SystemClock.elapsedRealtime());
            advertisedQuestAppGrant=QuestAppRuntime.isGranted(context);
            BugReporter.log("quest_share_sent","hid_ready="+hid+" capabilities="+caps);
        }
        advertisedDeviceControlReady=access;
        advertisedHidReady=hid;
        advertisedDisplayReady=display;
        shareHealth.announced(android.os.SystemClock.elapsedRealtime());
        shareAcknowledged=false;shareSentAtMs=android.os.SystemClock.elapsedRealtime();shareDirty=false;
    }
    private void handleToolCall(WebSocket socket,JSONObject msg,long acceptedQuestGrant,long acceptedHidGrant,long acceptedRevision){String id=String.valueOf(msg.opt("id"));String tool="";try{JSONObject outer=msg.getJSONObject("params").getJSONObject("arguments");tool=outer.optString("tool","");stage(socket,id,tool,"started");JSONObject args=outer.optJSONObject("arguments");if(args==null)args=new JSONObject();JSONObject data=execute(tool,args,acceptedQuestGrant,acceptedHidGrant,()->socket==ws&&!stopped.get()&&protocolConnected&&acceptedRevision==shareRevision);stage(socket,id,tool,"finished");socket.send(resultMessage(msg.opt("id"),data,false).toString());}catch(Exception e){try{stage(socket,id,tool,"failed");socket.send(resultMessage(msg.opt("id"),new JSONObject().put("ok",false).put("error",String.valueOf(e.getMessage())),true).toString());}catch(Exception ignored){}}}
    private JSONObject withGrantedScene(JSONObject frame)throws Exception{
        if(state.computerControl()&&DeviceControlService.isReady()){
            JSONObject scene=DeviceControlService.scene();
            frame.put("scene",scene);
            long timestamp=frame.optLong("timestamp_ms",-1L);
            frame.put("scene_frame_skew_ms",timestamp<0?JSONObject.NULL:scene.optLong("sampled_at_ms",System.currentTimeMillis())-timestamp);
            // Separate capture and accessibility queries are never atomic.
            frame.put("scene_frame_synchronized",false);
        }
        return frame;
    }
    private JSONObject execute(String tool,JSONObject args,long acceptedQuestGrant,long acceptedHidGrant,java.util.function.BooleanSupplier sessionActive)throws Exception{if(!sessionActive.getAsBoolean())throw new IllegalStateException("Share settings or connection changed; retry with current capabilities");switch(tool){case"computer_observe":if(!state.computerControl()||!DeviceControlService.isReady())throw new IllegalStateException("accessibility observation is not shared");return new JSONObject().put("ok",true).put("visual",false).put("scene",DeviceControlService.scene());case"computer_screenshot":if(!state.screenObserve()||screenCapture==null||!screenCapture.isReady())throw new IllegalStateException("display observation is not shared");return withGrantedScene(screenCapture.screenshot());case"vision_start":if(!state.screenObserve()||screenCapture==null||!screenCapture.isReady())throw new IllegalStateException("display observation is not shared");JSONObject startedVision=screenCapture.visionStart(args);refreshShare();return withGrantedScene(startedVision);case"vision_status":if(!state.screenObserve()||screenCapture==null||!screenCapture.isReady())throw new IllegalStateException("display observation is not shared");return withGrantedScene(screenCapture.visionStatus());case"vision_observe":if(!state.screenObserve()||screenCapture==null||!screenCapture.isReady())throw new IllegalStateException("display observation is not shared");return withGrantedScene(screenCapture.observe(args));case"vision_stop":if(!state.screenObserve()||screenCapture==null||!screenCapture.isReady())throw new IllegalStateException("display observation is not shared");QuestShizukuSupport.setHidTransportReady(false);JSONObject stoppedVision=screenCapture.visionStop();refreshShare();return stoppedVision;case"device_info":return deviceInfo();case"clipboard_read":return clipboardRead();case"clipboard_write":return clipboardWrite(args.optString("text",""));case"computer_input":String inputAction=args.optString("action","").trim().toLowerCase(Locale.ROOT);boolean semanticQuestInput=isQuest()&&QuestControlPolicy.needsAccessibility(inputAction,!SceneTargetIdentity.checkedTarget(args.optString("target_id","")).isEmpty());if(semanticQuestInput&&(!state.computerControl()||!DeviceControlService.isReady()))throw new IllegalStateException("Quest system navigation/semantic input needs the separately granted Android Accessibility service. HID-only sessions support relative pointer and physical keys; use the local headset controls when Accessibility is unavailable.");if(isQuest()&&acceptedHidGrant<0&&("mouse_down".equals(args.optString("action"))||"mouse_up".equals(args.optString("action"))))throw new IllegalStateException("Quest drag requires active local HID authorization");if(acceptedHidGrant>=0&&!semanticQuestInput){if(!hidReady())throw new IllegalStateException("Live Vision or HID session unavailable");JSONObject hid=QuestShizukuSupport.executeHid(args,acceptedHidGrant,()->sessionActive.getAsBoolean()&&hidReady());if(screenCapture!=null&&screenCapture.isReady())screenCapture.noteInteraction();return hid;}if(!state.computerControl()||!DeviceControlService.isReady())throw new IllegalStateException("computer control is not shared");if(!sessionActive.getAsBoolean())throw new IllegalStateException("Share settings or connection changed; observe current capabilities");if(semanticQuestInput&&"home".equals(inputAction)&&!DeviceControlService.supportsGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME))throw new IllegalStateException("Horizon OS does not expose the Home accessibility action; use the headset controller.");boolean observeAfter=args.optBoolean("observe_after",false);
        long beforeRevision=observeAfter?DeviceControlService.currentSceneRevision():-1L;
        long inputStarted=android.os.SystemClock.elapsedRealtime();
        JSONObject input=DeviceControlService.execute(args);
        input.put("device_dispatch_ms",android.os.SystemClock.elapsedRealtime()-inputStarted);
        if(screenCapture!=null&&screenCapture.isReady())screenCapture.noteInteraction();
        if(observeAfter){
            // Input has already been dispatched. Revocation or observation
            // failure must not make it appear safe to replay this mutation.
            input.put("observation_status","aborted_or_unavailable");
            if(sessionActive.getAsBoolean()&&state.computerControl()){
                try {
                    JSONObject scene=DeviceControlService.sceneAfterInteraction(beforeRevision,args.optLong("observe_wait_ms",180));
                    if(sessionActive.getAsBoolean()&&state.computerControl())
                        input.put("scene",scene).put("observation_status",scene.optString("observation_status"));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (Exception observationError) {
                    input.put("observation_status","observation_failed_after_dispatch");
                }
            }
        }
        if(!input.has("outcome_verified"))input.put("outcome_verified",false);
        return input;case"app_ops":boolean fullControl=state.computerControl()&&DeviceControlService.isReady();boolean quest=HelperEdition.isQuest(context.getPackageName());if(quest&&!sessionActive.getAsBoolean())throw new IllegalStateException("Quest session changed");boolean questGrant=acceptedQuestGrant>=0;if(!QuestControlPolicy.appOpsReady(fullControl,questGrant))throw new IllegalStateException("device app control is not shared");JSONObject app=questGrant?QuestAppRuntime.execute(context,args,acceptedQuestGrant,sessionActive):AndroidAppOps.execute(context,args);if(screenCapture!=null&&screenCapture.isReady())screenCapture.noteInteraction();return app;default:SafWorkspace local=requireWorkspace(sessionActive);switch(tool){case"workspace_info":return local.info(capabilities());case"file_read":case"code_read":return local.read(args);case"file_tree":case"code_tree":return local.tree(args);case"code_search":return local.search(args,false);case"code_grep":return local.search(args,true);case"file_edit":return local.edit(args);case"directory_create":return local.createDir(args);case"workspace_clear":return local.clear(args);case"file_ops":return local.fileOps(args);case"code_edit":return local.codeEdit(args);default:throw new IllegalArgumentException("unsupported Android workspace tool: "+tool);}}}
    private JSONObject clipboardRead()throws Exception{if(!state.clipboardRead())throw new IllegalStateException("clipboard read is not shared");ClipboardManager cm=(ClipboardManager)context.getSystemService(Context.CLIPBOARD_SERVICE);if(cm==null||!cm.hasPrimaryClip()||cm.getPrimaryClip()==null||cm.getPrimaryClip().getItemCount()==0)return new JSONObject().put("text","");CharSequence value=cm.getPrimaryClip().getItemAt(0).coerceToText(context);String text=value==null?"":value.toString();if(text.length()>1024*1024)text=text.substring(0,1024*1024);return new JSONObject().put("text",text);}
    private JSONObject clipboardWrite(String text)throws Exception{if(!state.clipboardWrite())throw new IllegalStateException("clipboard write is not shared");String value=text==null?"":text;if(value.length()>1024*1024)value=value.substring(0,1024*1024);ClipboardManager cm=(ClipboardManager)context.getSystemService(Context.CLIPBOARD_SERVICE);if(cm==null)throw new IllegalStateException("clipboard service unavailable");cm.setPrimaryClip(ClipData.newPlainText("AILinux Helper",value));return new JSONObject().put("ok",true).put("bytes",value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length); }
    private void stage(WebSocket socket,String id,String tool,String stage)throws Exception{socket.send(new JSONObject().put("jsonrpc","2.0").put("method","workspace/tool_stage").put("params",new JSONObject().put("request_id",id).put("tool",tool).put("stage",stage)).toString());}
    private JSONObject resultMessage(Object id,JSONObject data,boolean error)throws Exception{JSONObject structured=new JSONObject(data.toString());JSONArray content=new JSONArray();String mime=structured.optString("mime",structured.optString("mimeType",""));String encoded=structured.optString("data","");if(!error&&mime.startsWith("image/")&&!encoded.isEmpty()){content.put(new JSONObject().put("type","image").put("data",encoded).put("mimeType",mime));structured.remove("data");structured.put("mimeType",mime);}else content.put(new JSONObject().put("type","text").put("text",data.toString()));JSONObject r=new JSONObject().put("content",content).put("structuredContent",structured).put("isError",error);return new JSONObject().put("jsonrpc","2.0").put("id",id==null?JSONObject.NULL:id).put("result",r);}
    private static boolean pairingCredentialRejected(int code){return code==4003||code==4403;}

    @Override public synchronized void onClosing(WebSocket socket,int code,String reason){
        if(socket!=ws){socket.close(code,reason);return;}
        // Acknowledge the peer close, then fence all work from this socket.
        boolean beforeHandshake=!protocolConnected;
        ws=null;
        try{socket.close(code,reason);}catch(Exception ignored){}
        if(pairingCredentialRejected(code))handleRejectedTransportCredential(beforeHandshake);
        else{closeTransport(false);scheduleReconnect("Server disconnected ("+code+")");}
    }

    @Override public synchronized void onClosed(WebSocket socket,int code,String reason){
        if(socket!=ws)return;
        boolean beforeHandshake=!protocolConnected;
        ws=null;
        if(pairingCredentialRejected(code))handleRejectedTransportCredential(beforeHandshake);
        else{closeTransport(false);scheduleReconnect("Disconnected ("+code+")");}
    }

    @Override public synchronized void onFailure(WebSocket socket,Throwable t,Response response){
        if(socket!=ws)return;
        closeTransport(false);
        BugReporter.log("websocket_failure",t==null?"unknown":t.getClass().getSimpleName());
        scheduleReconnect(response==null?"Connection lost ("+(t==null?"unknown":t.getClass().getSimpleName())+")"
                :"WebSocket connection rejected (HTTP "+response.code()+")");
    }
    private synchronized void cancelReconnect(){retryGeneration.invalidate();ScheduledFuture<?> f=reconnectFuture;if(f!=null)f.cancel(false);reconnectFuture=null;}
    private synchronized void cancelHandshakeWatchdog(){ScheduledFuture<?> f=handshakeFuture;if(f!=null)f.cancel(false);handshakeFuture=null;}
    private synchronized void cancelHealthWatchdog(){ScheduledFuture<?> f=healthFuture;if(f!=null)f.cancel(false);healthFuture=null;}
    private synchronized void startHandshakeWatchdog(WebSocket socket){
        cancelHandshakeWatchdog();
        handshakeFuture=timer.schedule(()->{
            synchronized(ProtocolClient.this){
                if(stopped.get()||socket!=ws||protocolConnected)return;
                closeTransport(false);
                scheduleReconnect("Protocol handshake timeout");
            }
        },6,TimeUnit.SECONDS);
    }

    private synchronized void startHealthWatchdog(WebSocket socket){
        cancelHealthWatchdog();
        healthFuture=timer.scheduleWithFixedDelay(()->{
            synchronized(ProtocolClient.this){
                if(stopped.get()||socket!=ws||!protocolConnected)return;
                long now=android.os.SystemClock.elapsedRealtime();
                if(!shareAcknowledged&&shareSentAtMs>0&&now-shareSentAtMs>15000L){
                    closeTransport(false);scheduleReconnect("Share acknowledgement timeout");return;
                }
                long silence=lastInboundAtMs<=0L?0L:now-lastInboundAtMs;
                if(silence>(hidReady()?QuestHidLifetime.SERVER_SILENCE_MS:45000L)){
                    closeTransport(false);scheduleReconnect("Executor heartbeat timeout");return;
                }
                boolean access=state.computerControl()&&DeviceControlService.isReady();
                if(access!=advertisedDeviceControlReady||hidReady()!=advertisedHidReady||displayReady()!=advertisedDisplayReady
                        ||(isQuest()&&QuestAppRuntime.isGranted(context)!=advertisedQuestAppGrant)){
                    shareDirty=true;
                }
                try{
                    if(shareHealth.diagnosticDue(now)){
                        JSONObject vision=screenCapture==null?new JSONObject():screenCapture.visionStatus();
                        BugReporter.log("workspace_health", "lease_ack="+pairedLeaseAcknowledged
                                +" share_ack="+shareAcknowledged+" capture_ready="+displayReady()
                                +" frame_age_ms="+vision.optLong("frame_age_ms",-1)
                                +" capabilities="+capabilities().toString());
                    }
                    // Reconcile on the same acknowledged lease, never generate a new ID.
                    if(shareHealth.reannounceDue(now,resumedSocket,pairedLeaseAcknowledged,shareAcknowledged,displayReady()))shareDirty=true;
                    if(isQuest()&&questShare.refreshDue(now,resumedSocket&&pairedLeaseAcknowledged,hidReady(),shareAcknowledged))
                        shareDirty=true;
                    if(shareDirty)applyShareUpdate();
                    if(socket==ws){
                        requireQueued(socket,new JSONObject().put("jsonrpc","2.0").put("method","ping")
                                .put("params",new JSONObject().put("client_ts",System.currentTimeMillis())));
                    }
                }catch(Exception e){
                    closeTransport(false);scheduleReconnect("Executor heartbeat failed");
                }
            }
        },5,5,TimeUnit.SECONDS);
    }

    private synchronized void scheduleReconnect(String message){
        if(stopped.get())return;
        connecting.set(false);
        ScheduledFuture<?> f=reconnectFuture;
        if(f!=null&&!f.isDone())return;
        // A failed attempt can no longer publish credentials, even before retry.
        pairing.invalidateAttempt();
        listener.onState(message+" · reconnecting");
        long delay=Math.min(30,1L<<Math.min(5,reconnectAttempt++));
        final long scheduled=retryGeneration.replace();
        reconnectFuture=timer.schedule(()->{
            synchronized(ProtocolClient.this){
                if(stopped.get()||!retryGeneration.isCurrent(scheduled))return;
                reconnectFuture=null;
                connect();
            }
        },delay,TimeUnit.SECONDS);
    }
}
