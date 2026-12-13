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
    static final String VERSION="2.90.39-android";
    static final String BASE="https://api.ailinux.me";
    private static final String TAG="AILinuxWorkspace";
    private final Context context; private final StateStore state; private final Listener listener;
    private final OkHttpClient http=new OkHttpClient.Builder().pingInterval(25, TimeUnit.SECONDS).retryOnConnectionFailure(true).build();
    private final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor(); private final ExecutorService tools=Executors.newSingleThreadExecutor();
    private volatile WebSocket ws; private volatile String handoffCode=""; private volatile int reconnectAttempt=0; private volatile ScheduledFuture<?> reconnectFuture; private volatile ScheduledFuture<?> handshakeFuture; private volatile ScheduledFuture<?> healthFuture; private volatile boolean protocolConnected=false; private volatile boolean advertisedDeviceControlReady=false; private volatile boolean advertisedHidReady=false; private volatile boolean resumedSocket=false; private volatile long lastInboundAtMs=0L; private final AtomicBoolean stopped=new AtomicBoolean(true); private final AtomicBoolean connecting=new AtomicBoolean(false);
    private SafWorkspace workspace;
    private final ScreenCapture screenCapture;
    private final JSONArray readCaps=new JSONArray().put("workspace_info").put("file_read").put("file_tree").put("code_read").put("code_tree").put("code_search").put("code_grep").put("file_ops");

    ProtocolClient(Context context, Listener listener, ScreenCapture screenCapture){this.context=context.getApplicationContext();this.state=new StateStore(context);this.listener=listener;this.screenCapture=screenCapture;}
    private String clientVersion(){
        if(!HelperEdition.isQuest(context.getPackageName()))return VERSION;
        try{return context.getPackageManager().getPackageInfo(context.getPackageName(),0).versionName;}
        catch(android.content.pm.PackageManager.NameNotFoundException e){return "quest-preview";}
    }
    void setHandoffCode(String code){handoffCode=code==null?"":code.trim().toUpperCase(Locale.ROOT);}
    void start(){stopped.set(false);cancelReconnect();WebSocket current=ws;if(current!=null)return;connect();}
    void onNetworkAvailable(){if(stopped.get()||ws!=null||connecting.get())return;reconnectAttempt=0;cancelReconnect();listener.onState("Network available · reconnecting");connect();}
    void onNetworkLost(){if(stopped.get())return;QuestShizukuSupport.setHidTransportReady(false);WebSocket socket=ws;if(socket==null)return;listener.onState("Network lost · reconnecting");cancelHandshakeWatchdog();cancelHealthWatchdog();protocolConnected=false;lastInboundAtMs=0L;ws=null;connecting.set(false);try{socket.cancel();}catch(Exception ignored){}scheduleReconnect("Network lost");}
    void stop(boolean revoke){QuestShizukuSupport.setHidTransportReady(false);if(revoke)QuestAppRuntime.revoke();stopped.set(true);cancelReconnect();cancelHandshakeWatchdog();cancelHealthWatchdog();protocolConnected=false;lastInboundAtMs=0L;connecting.set(false);WebSocket s=ws;if(s!=null){if(revoke){try{s.send(new JSONObject().put("jsonrpc","2.0").put("method","workspace/revoke").put("params",new JSONObject()).toString());}catch(Exception ignored){}}s.close(1000,"user disconnect");}ws=null;if(revoke){handoffCode="";state.clearCredentials();}listener.onState("Disconnected");}

    void startNewPairing(){QuestAppRuntime.rotatePairing(()->stop(true));start();}

    private boolean hidReady(){return state.screenObserve()&&screenCapture!=null&&screenCapture.isReady()&&QuestShizukuSupport.hidReady();}
    private JSONArray capabilities(){return capabilities(state.computerControl()&&DeviceControlService.isReady(),hidReady());}
    private JSONArray capabilities(boolean inputReady,boolean hidReady){JSONArray out=new JSONArray();if(state.tree()!=null){for(int i=0;i<readCaps.length();i++)out.put(readCaps.optString(i));if("write".equals(state.mode()))out.put("file_edit").put("directory_create").put("workspace_clear").put("code_edit");}if(inputReady)out.put("computer_observe");if(inputReady||hidReady)out.put("computer_input");if(QuestControlPolicy.appOpsReady(inputReady,QuestAppRuntime.isGranted(context)))out.put("app_ops");if(state.screenObserve()&&screenCapture!=null&&screenCapture.isReady())out.put("computer_screenshot").put("vision_start").put("vision_status").put("vision_observe").put("vision_stop");if(state.clipboardRead())out.put("clipboard_read");if(state.clipboardWrite())out.put("clipboard_write");if(state.resourceAdvertise())out.put("device_info");if(state.remoteCompute())out.put("compute_execute");return out;}
    private String workspaceMode(){return state.tree()==null?"off":state.mode();}
    private SafWorkspace requireWorkspace(){if(workspace==null)throw new IllegalStateException("workspace capability is not shared");return workspace;}
    private JSONObject deviceResources()throws Exception{JSONObject out=new JSONObject().put("platform","android").put("os_version",Build.VERSION.RELEASE).put("model",Build.MODEL).put("arch",Build.SUPPORTED_ABIS.length>0?Build.SUPPORTED_ABIS[0]:System.getProperty("os.arch","")).put("cpu_cores",Runtime.getRuntime().availableProcessors());if(HelperEdition.isQuest(context.getPackageName()))out.put("helper_edition","quest-preview").put("quest_runtime",QuestAppRuntime.runtimeInfo(context,(state.computerControl()&&DeviceControlService.isReady())||hidReady(),state.remoteCompute()));ActivityManager manager=(ActivityManager)context.getSystemService(Context.ACTIVITY_SERVICE);if(manager!=null){ActivityManager.MemoryInfo info=new ActivityManager.MemoryInfo();manager.getMemoryInfo(info);out.put("ram_bytes",info.totalMem);}return out;}
    private JSONObject deviceInfo()throws Exception{if(!state.resourceAdvertise())throw new IllegalStateException("device info is not shared");JSONObject out=deviceResources();Intent battery=context.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));if(battery!=null){int level=battery.getIntExtra(BatteryManager.EXTRA_LEVEL,-1),scale=battery.getIntExtra(BatteryManager.EXTRA_SCALE,-1),status=battery.getIntExtra(BatteryManager.EXTRA_STATUS,-1),plugged=battery.getIntExtra(BatteryManager.EXTRA_PLUGGED,0),temperature=battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,Integer.MIN_VALUE),voltage=battery.getIntExtra(BatteryManager.EXTRA_VOLTAGE,-1);JSONObject b=new JSONObject().put("charging",status==BatteryManager.BATTERY_STATUS_CHARGING||status==BatteryManager.BATTERY_STATUS_FULL).put("plugged_usb",(plugged&BatteryManager.BATTERY_PLUGGED_USB)!=0).put("plugged_ac",(plugged&BatteryManager.BATTERY_PLUGGED_AC)!=0).put("plugged_wireless",Build.VERSION.SDK_INT>=17&&(plugged&BatteryManager.BATTERY_PLUGGED_WIRELESS)!=0);if(level>=0&&scale>0)b.put("level_percent",Math.round(level*1000f/scale)/10.0);if(temperature!=Integer.MIN_VALUE)b.put("temperature_c",temperature/10.0);if(voltage>=0)b.put("voltage_mv",voltage);out.put("battery",b);}UsbManager usb=(UsbManager)context.getSystemService(Context.USB_SERVICE);if(usb!=null)out.put("usb_host_devices",usb.getDeviceList().size());return out;}
    private JSONObject nativeShareProfile(boolean accessibilityControl,boolean hidReady)throws Exception{JSONObject resources=new JSONObject().put("advertise",state.resourceAdvertise());if(state.resourceAdvertise())resources.put("inventory",deviceResources());boolean display=state.screenObserve()&&screenCapture!=null&&screenCapture.isReady();boolean controlRequested=state.computerControl();boolean accessibilityReady=DeviceControlService.isReady();boolean control=accessibilityControl||hidReady;boolean questAppGrant=QuestAppRuntime.isGranted(context);return new JSONObject().put("visibility",state.visibility()).put("clipboard",new JSONObject().put("read",state.clipboardRead()).put("write",state.clipboardWrite())).put("display",new JSONObject().put("observe",display).put("control",control)).put("device",new JSONObject().put("observe",false).put("requested",controlRequested||questAppGrant||hidReady).put("accessibility_ready",accessibilityReady).put("hid_input_ready",hidReady).put("app_control_only",questAppGrant&&!control).put("control",control||questAppGrant)).put("resources",resources).put("compute",new JSONObject().put("remote_requested",state.remoteCompute()).put("runtime","triforce_docker").put("available",state.remoteCompute()).put("ephemeral",true).put("internet","public_only").put("workspace_path","~/workspace"));}
    private void connect(){
        if(stopped.get()||!connecting.compareAndSet(false,true))return;
        // An empty capability manifest is a valid, safe pairing state.
        // Nothing becomes executable until the user explicitly grants it.
        workspace=null;
        if(state.tree()!=null){try{workspace=new SafWorkspace(context,state.tree(),"write".equals(state.mode()));}
        catch(Exception e){connecting.set(false);listener.onState("Workspace unavailable: "+e.getMessage());return;}}
        listener.onState("Connecting executor…");
        if(!handoffCode.isEmpty()){openSocket("handoff_code",handoffCode);return;}
        String pair=state.pairCode();
        String resume=state.resumeToken();
        // A waiting share may hold both values: the pair code stays visible for
        // the AI-side one-time claim, while transport reconnects always prefer
        // the durable resume credential.
        if(resume!=null&&!resume.isEmpty()){
            final RequestBody body;
            try{body=RequestBody.create(new JSONObject().put("resume_token",resume).toString(),MediaType.parse("application/json"));}
            catch(Exception e){connecting.set(false);listener.onState("Could not prepare resume request");return;}
            http.newCall(new Request.Builder().url(BASE+"/v1/mcp/workspace/resume-ticket").post(body).build()).enqueue(new Callback(){
                public void onFailure(Call c,IOException e){scheduleReconnect("Resume ticket failed");}
                public void onResponse(Call c,Response r)throws IOException{
                    try(Response x=r){
                        if(x.code()==403){
                            state.clearResumeToken();
                            if(pair!=null&&!pair.isEmpty()){
                                listener.onState("Saved workspace lease rotated · retrying the pending Share ID");
                                requestSocketTicket(pair);
                            }else{
                                connecting.set(false);stopped.set(true);
                                listener.onState("Saved workspace lease expired · tap Generate new Share ID");
                            }
                            return;
                        }
                        if(!x.isSuccessful()){scheduleReconnect("Resume rejected: "+x.code());return;}
                        ResponseBody responseBody=x.body();
                        if(responseBody==null){scheduleReconnect("Resume returned no body");return;}
                        JSONObject payload=new JSONObject(responseBody.string());
                        String ticket=payload.optString("socket_ticket",payload.optString("pair_code","")).trim().toUpperCase(Locale.ROOT);
                        if(ticket.isEmpty())scheduleReconnect("Resume returned no ticket");else openSocket("socket_ticket",ticket,true);
                    }catch(Exception e){scheduleReconnect("Resume error");}
                }
            });
            return;
        }
        if(pair!=null&&!pair.isEmpty()){listener.onPairCode(pair);requestSocketTicket(pair);return;}
        createPairTicket();
    }
    private void createPairTicket(){
        listener.onState("Creating one-time workspace Share ID…");
        http.newCall(new Request.Builder().url(BASE+"/v1/mcp/workspace/pair-ticket").post(RequestBody.create(new byte[0],null)).build()).enqueue(new Callback(){
            public void onFailure(Call c,IOException e){scheduleReconnect("Pair ticket failed");}
            public void onResponse(Call c,Response r)throws IOException{
                try(Response x=r){
                    if(!x.isSuccessful()){scheduleReconnect("Pair ticket rejected: "+x.code());return;}
                    ResponseBody responseBody=x.body();
                    if(responseBody==null){scheduleReconnect("Pair ticket returned no body");return;}
                    JSONObject payload=new JSONObject(responseBody.string());
                    String code=payload.optString("pair_code","").trim().toUpperCase(Locale.ROOT);
                    String ticket=payload.optString("socket_ticket","").trim().toUpperCase(Locale.ROOT);
                    if(code.isEmpty()){scheduleReconnect("Pair ticket returned no code");return;}
                    state.setPairCode(code);
                    listener.onPairCode(code);
                    // P0: onState() is rendered into the foreground notification,
                    // so it must not carry the pairing credential. The code is
                    // delivered to the app UI through onPairCode() instead.
                    listener.onState("Waiting for AI claim · open the app for the Share ID");
                    if(ticket.isEmpty())requestSocketTicket(code);else openSocket("socket_ticket",ticket);
                }catch(Exception e){scheduleReconnect("Pair ticket error");}
            }
        });
    }
    private void requestSocketTicket(String pair){
        final RequestBody body;
        try{body=RequestBody.create(new JSONObject().put("pair_code",pair).toString(),MediaType.parse("application/json"));}
        catch(Exception e){connecting.set(false);scheduleReconnect("Could not prepare socket ticket request");return;}
        http.newCall(new Request.Builder().url(BASE+"/v1/mcp/workspace/socket-ticket").post(body).build()).enqueue(new Callback(){
            public void onFailure(Call c,IOException e){scheduleReconnect("Socket ticket failed");}
            public void onResponse(Call c,Response r)throws IOException{
                try(Response x=r){
                    if(x.code()==403){connecting.set(false);stopped.set(true);listener.onState("Share ID invalid or expired · tap Generate new Share ID");return;}
                    if(!x.isSuccessful()){scheduleReconnect("Socket ticket rejected: "+x.code());return;}
                    ResponseBody responseBody=x.body();
                    if(responseBody==null){scheduleReconnect("Socket ticket returned no body");return;}
                    String ticket=new JSONObject(responseBody.string()).optString("socket_ticket","").trim().toUpperCase(Locale.ROOT);
                    if(ticket.isEmpty())scheduleReconnect("Socket ticket returned no ticket");else openSocket("socket_ticket",ticket);
                }catch(Exception e){scheduleReconnect("Socket ticket error");}
            }
        });
    }
    private static String enc(String value){try{return URLEncoder.encode(value,"UTF-8").replace("+","%20");}catch(Exception e){throw new IllegalArgumentException("URL encoding failed",e);}}
    private void openSocket(String key,String code){openSocket(key,code,false);}
    private void openSocket(String key,String code,boolean resumed){
        QuestShizukuSupport.setHidTransportReady(false);resumedSocket=resumed;
        String url="wss://api.ailinux.me/v1/mcp/node/connect?mode=workspace&client_version="+enc(clientVersion());
        Request.Builder request=new Request.Builder().url(url).header("X-AILinux-Machine-Id",state.machineId());
        if("handoff_code".equals(key))request.header("X-AILinux-Handoff-Code",code);
        else if("socket_ticket".equals(key))request.header("X-AILinux-Socket-Ticket",code);
        else { connecting.set(false); scheduleReconnect("Unsupported workspace transport credential"); return; }
        WebSocket previous=ws;WebSocket next=http.newWebSocket(request.build(),this);ws=next;if(previous!=null&&previous!=next)previous.cancel();
    }
    @Override public void onOpen(WebSocket socket,Response response){if(socket!=ws){socket.cancel();return;}connecting.set(false);cancelReconnect();reconnectAttempt=0;protocolConnected=false;lastInboundAtMs=android.os.SystemClock.elapsedRealtime();startHandshakeWatchdog(socket);listener.onState("Transport connected · waiting for protocol handshake");}
    @Override public void onMessage(WebSocket socket,String text){if(socket!=ws||stopped.get())return;lastInboundAtMs=android.os.SystemClock.elapsedRealtime();try{JSONObject msg=new JSONObject(text);String error=msg.optString("error","");if(!error.isEmpty()){QuestShizukuSupport.setHidTransportReady(false);String normalizedError=error.toLowerCase(Locale.ROOT);if(normalizedError.contains("workspace credential")||normalizedError.contains("pairing code")){connecting.set(false);stopped.set(true);handoffCode="";cancelHandshakeWatchdog();cancelHealthWatchdog();listener.onState("Share ID invalid or expired · tap Generate new Share ID");try{socket.close(1000,"pairing credential rejected");}catch(Exception ignored){}}else listener.onState("Server error · "+error);return;}String method=msg.optString("method","");if("connected".equals(method)){protocolConnected=true;cancelHandshakeWatchdog();startHealthWatchdog(socket);sendHello(socket);return;}if("workspace/shared".equals(method)||"workspace/paired".equals(method)){JSONObject p=msg.optJSONObject("params");if(p!=null&&p.optBoolean("ok",true)){boolean waiting=p.optBoolean("waiting_for_session",false);QuestShizukuSupport.setHidTransportReady(resumedSocket&&protocolConnected&&!waiting&&state.screenObserve()&&screenCapture!=null&&screenCapture.isReady());String token=p.optString("resume_token","");if(!token.isEmpty()){if(waiting){state.setResumeToken(token);listener.onResumeToken(token);String visiblePair=state.pairCode();if(visiblePair!=null&&!visiblePair.isEmpty())listener.onPairCode(visiblePair);}else{state.setResumeCredential(token);handoffCode="";listener.onPairCode("");listener.onResumeToken(token);}}listener.onState(waiting?"Share ready · send the one-time Share ID to your AI":"Workspace connected · "+state.mode());}else QuestShizukuSupport.setHidTransportReady(false);return;}if("workspace/detached".equals(method)){QuestShizukuSupport.setHidTransportReady(false);listener.onState("AI detached · lease retained");return;}if("ping".equals(method)){socket.send(new JSONObject().put("jsonrpc","2.0").put("method","pong").put("params",msg.optJSONObject("params")==null?new JSONObject():msg.optJSONObject("params")).toString());return;}if("tools/call".equals(method)){final long acceptedQuestGrant=QuestAppRuntime.captureGrant(context);final long acceptedHidGrant=QuestShizukuSupport.captureHidGrant();tools.submit(()->handleToolCall(socket,msg,acceptedQuestGrant,acceptedHidGrant));}}
        catch(Exception e){QuestShizukuSupport.setHidTransportReady(false);BugReporter.log("protocol_error",e.getClass().getSimpleName()+" · "+e.getMessage());Log.e(TAG,"protocol message",e);listener.onState("Protocol error: "+e.getMessage());}}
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
        boolean access=state.computerControl()&&DeviceControlService.isReady();
        boolean hid=hidReady();
        JSONArray caps=capabilities(access,hid);
        String mode=workspaceMode();
        requireQueued(socket,new JSONObject().put("jsonrpc","2.0").put("method","workspace/share").put("params",new JSONObject().put("task","").put("visibility",state.visibility()).put("access_mode",mode).put("mode",mode).put("capabilities",caps).put("resources",new JSONObject().put("workspace",new JSONObject().put("enabled",workspace!=null).put("mode",mode)).put("native",nativeShareProfile(access,hid)))));
        advertisedDeviceControlReady=access;
        advertisedHidReady=hid;
    }
    private void handleToolCall(WebSocket socket,JSONObject msg,long acceptedQuestGrant,long acceptedHidGrant){String id=String.valueOf(msg.opt("id"));String tool="";try{JSONObject outer=msg.getJSONObject("params").getJSONObject("arguments");tool=outer.optString("tool","");stage(socket,id,tool,"started");JSONObject args=outer.optJSONObject("arguments");if(args==null)args=new JSONObject();JSONObject data=execute(tool,args,acceptedQuestGrant,acceptedHidGrant,()->socket==ws&&!stopped.get()&&protocolConnected);stage(socket,id,tool,"finished");socket.send(resultMessage(msg.opt("id"),data,false).toString());}catch(Exception e){try{stage(socket,id,tool,"failed");socket.send(resultMessage(msg.opt("id"),new JSONObject().put("ok",false).put("error",String.valueOf(e.getMessage())),true).toString());}catch(Exception ignored){}}}
    private JSONObject withGrantedScene(JSONObject frame)throws Exception{if(state.computerControl()&&DeviceControlService.isReady())frame.put("scene",DeviceControlService.scene());return frame;}
    private JSONObject execute(String tool,JSONObject args,long acceptedQuestGrant,long acceptedHidGrant,java.util.function.BooleanSupplier sessionActive)throws Exception{switch(tool){case"computer_observe":if(!state.computerControl()||!DeviceControlService.isReady())throw new IllegalStateException("accessibility observation is not shared");return new JSONObject().put("ok",true).put("visual",false).put("scene",DeviceControlService.scene());case"computer_screenshot":if(!state.screenObserve()||screenCapture==null||!screenCapture.isReady())throw new IllegalStateException("display observation is not shared");return withGrantedScene(screenCapture.screenshot());case"vision_start":if(!state.screenObserve()||screenCapture==null||!screenCapture.isReady())throw new IllegalStateException("display observation is not shared");return withGrantedScene(screenCapture.visionStart(args));case"vision_status":if(!state.screenObserve()||screenCapture==null||!screenCapture.isReady())throw new IllegalStateException("display observation is not shared");return withGrantedScene(screenCapture.visionStatus());case"vision_observe":if(!state.screenObserve()||screenCapture==null||!screenCapture.isReady())throw new IllegalStateException("display observation is not shared");return withGrantedScene(screenCapture.observe(args));case"vision_stop":if(!state.screenObserve()||screenCapture==null||!screenCapture.isReady())throw new IllegalStateException("display observation is not shared");return screenCapture.visionStop();case"device_info":return deviceInfo();case"clipboard_read":return clipboardRead();case"clipboard_write":return clipboardWrite(args.optString("text",""));case"computer_input":if(acceptedHidGrant>=0){if(!hidReady()){QuestShizukuSupport.setHidTransportReady(false);throw new IllegalStateException("Live Vision or HID session unavailable");}JSONObject hid=QuestShizukuSupport.executeHid(args,acceptedHidGrant,()->sessionActive.getAsBoolean()&&hidReady());if(screenCapture!=null&&screenCapture.isReady())screenCapture.noteInteraction();return hid;}if(!state.computerControl()||!DeviceControlService.isReady())throw new IllegalStateException("computer control is not shared");long beforeEvent=DeviceControlService.currentEventId();JSONObject input=DeviceControlService.execute(args);if(screenCapture!=null&&screenCapture.isReady())screenCapture.noteInteraction();if(args.optBoolean("observe_after",false))input.put("scene",DeviceControlService.sceneAfterInteraction(beforeEvent,args.optLong("observe_wait_ms",180)));return input;case"app_ops":boolean fullControl=state.computerControl()&&DeviceControlService.isReady();boolean quest=HelperEdition.isQuest(context.getPackageName());if(quest&&!sessionActive.getAsBoolean())throw new IllegalStateException("Quest session changed");boolean questGrant=acceptedQuestGrant>=0;if(!QuestControlPolicy.appOpsReady(fullControl,questGrant))throw new IllegalStateException("device app control is not shared");JSONObject app=questGrant?QuestAppRuntime.execute(context,args,acceptedQuestGrant,sessionActive):AndroidAppOps.execute(context,args);if(screenCapture!=null&&screenCapture.isReady())screenCapture.noteInteraction();return app;default:SafWorkspace local=requireWorkspace();switch(tool){case"workspace_info":return local.info(capabilities());case"file_read":case"code_read":return local.read(args);case"file_tree":case"code_tree":return local.tree(args);case"code_search":return local.search(args,false);case"code_grep":return local.search(args,true);case"file_edit":return local.edit(args);case"directory_create":return local.createDir(args);case"workspace_clear":return local.clear(args);case"file_ops":return local.fileOps(args);case"code_edit":return local.codeEdit(args);default:throw new IllegalArgumentException("unsupported Android workspace tool: "+tool);}}}
    private JSONObject clipboardRead()throws Exception{if(!state.clipboardRead())throw new IllegalStateException("clipboard read is not shared");ClipboardManager cm=(ClipboardManager)context.getSystemService(Context.CLIPBOARD_SERVICE);if(cm==null||!cm.hasPrimaryClip()||cm.getPrimaryClip()==null||cm.getPrimaryClip().getItemCount()==0)return new JSONObject().put("text","");CharSequence value=cm.getPrimaryClip().getItemAt(0).coerceToText(context);String text=value==null?"":value.toString();if(text.length()>1024*1024)text=text.substring(0,1024*1024);return new JSONObject().put("text",text);}
    private JSONObject clipboardWrite(String text)throws Exception{if(!state.clipboardWrite())throw new IllegalStateException("clipboard write is not shared");String value=text==null?"":text;if(value.length()>1024*1024)value=value.substring(0,1024*1024);ClipboardManager cm=(ClipboardManager)context.getSystemService(Context.CLIPBOARD_SERVICE);if(cm==null)throw new IllegalStateException("clipboard service unavailable");cm.setPrimaryClip(ClipData.newPlainText("AILinux Helper",value));return new JSONObject().put("ok",true).put("bytes",value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length); }
    private void stage(WebSocket socket,String id,String tool,String stage)throws Exception{socket.send(new JSONObject().put("jsonrpc","2.0").put("method","workspace/tool_stage").put("params",new JSONObject().put("request_id",id).put("tool",tool).put("stage",stage)).toString());}
    private JSONObject resultMessage(Object id,JSONObject data,boolean error)throws Exception{JSONObject structured=new JSONObject(data.toString());JSONArray content=new JSONArray();String mime=structured.optString("mime",structured.optString("mimeType",""));String encoded=structured.optString("data","");if(!error&&mime.startsWith("image/")&&!encoded.isEmpty()){content.put(new JSONObject().put("type","image").put("data",encoded).put("mimeType",mime));structured.remove("data");structured.put("mimeType",mime);}else content.put(new JSONObject().put("type","text").put("text",data.toString()));JSONObject r=new JSONObject().put("content",content).put("structuredContent",structured).put("isError",error);return new JSONObject().put("jsonrpc","2.0").put("id",id==null?JSONObject.NULL:id).put("result",r);}
    private static boolean pairingCredentialRejected(int code){return code==4003||code==4403;}
    @Override public void onClosing(WebSocket socket,int code,String reason){
        if(socket!=ws){socket.close(code,reason);return;}
        QuestShizukuSupport.setHidTransportReady(false);
        // OkHttp expects the client to acknowledge a peer-initiated close. During
        // a TriForce restart the server sends 1012; waiting only for onClosed can
        // leave the foreground executor attached to a dead socket indefinitely.
        cancelHandshakeWatchdog();cancelHealthWatchdog();protocolConnected=false;lastInboundAtMs=0L;ws=null;connecting.set(false);
        if(pairingCredentialRejected(code)){
            // Keep the rejected code visible. Never silently rotate a code the
            // user copied into an AI chat; only the explicit New Pair action may
            // mint a replacement credential.
            stopped.set(true);handoffCode="";
            try{socket.close(code,reason);}catch(Exception ignored){}
            listener.onState("Share ID invalid or expired · tap Generate new Share ID");
            return;
        }
        try{socket.close(code,reason);}catch(Exception ignored){}
        if(!stopped.get())scheduleReconnect("Server disconnected ("+code+")");
    }
    @Override public void onClosed(WebSocket socket,int code,String reason){
        if(socket!=ws)return;
        QuestShizukuSupport.setHidTransportReady(false);
        cancelHandshakeWatchdog();cancelHealthWatchdog();protocolConnected=false;lastInboundAtMs=0L;
        if(pairingCredentialRejected(code)){
            ws=null;connecting.set(false);stopped.set(true);handoffCode="";
            listener.onState("Share ID invalid or expired · tap Generate new Share ID");
            return;
        }
        if(socket!=ws)return;ws=null;connecting.set(false);if(!stopped.get())scheduleReconnect("Disconnected ("+code+")");
    }
    @Override public void onFailure(WebSocket socket,Throwable t,Response response){if(socket!=ws)return;QuestShizukuSupport.setHidTransportReady(false);cancelHandshakeWatchdog();cancelHealthWatchdog();protocolConnected=false;lastInboundAtMs=0L;ws=null;connecting.set(false);String detail=t==null?"unknown":t.getClass().getSimpleName()+(t.getMessage()==null?"":" · "+t.getMessage());BugReporter.log("websocket_failure",detail);Log.w(TAG,"WebSocket failure: "+detail,t);if(!stopped.get())scheduleReconnect("Connection lost · "+detail);}
    private synchronized void cancelReconnect(){ScheduledFuture<?> f=reconnectFuture;if(f!=null)f.cancel(false);reconnectFuture=null;}
    private synchronized void cancelHandshakeWatchdog(){ScheduledFuture<?> f=handshakeFuture;if(f!=null)f.cancel(false);handshakeFuture=null;}
    private synchronized void cancelHealthWatchdog(){ScheduledFuture<?> f=healthFuture;if(f!=null)f.cancel(false);healthFuture=null;}
    private synchronized void startHandshakeWatchdog(WebSocket socket){
        cancelHandshakeWatchdog();
        handshakeFuture=timer.schedule(()->{
            synchronized(ProtocolClient.this){handshakeFuture=null;}
            if(stopped.get()||socket!=ws||protocolConnected)return;
            listener.onState("Protocol handshake timed out · reconnecting");
            try{socket.cancel();}catch(Exception ignored){}
            if(socket==ws){ws=null;connecting.set(false);}
            scheduleReconnect("Protocol handshake timeout");
        },6,TimeUnit.SECONDS);
    }
    private synchronized void startHealthWatchdog(WebSocket socket){
        cancelHealthWatchdog();
        healthFuture=timer.scheduleWithFixedDelay(()->{
            if(stopped.get()||socket!=ws||!protocolConnected)return;
            long now=android.os.SystemClock.elapsedRealtime();
            long silence=lastInboundAtMs<=0L?0L:now-lastInboundAtMs;
            if(silence>(hidReady()?20000L:45000L)){
                QuestShizukuSupport.setHidTransportReady(false);
                listener.onState("Executor heartbeat stale · reconnecting");
                try{socket.cancel();}catch(Exception ignored){}
                if(socket==ws){ws=null;connecting.set(false);protocolConnected=false;lastInboundAtMs=0L;}
                cancelHealthWatchdog();
                scheduleReconnect("Executor heartbeat timeout");
                return;
            }
            boolean currentDeviceControlReady=state.computerControl()&&DeviceControlService.isReady();
            if(currentDeviceControlReady!=advertisedDeviceControlReady){
                QuestShizukuSupport.setHidTransportReady(false);
                listener.onState("Android control capability changed · refreshing workspace share");
                try{socket.cancel();}catch(Exception ignored){}
                if(socket==ws){ws=null;connecting.set(false);protocolConnected=false;lastInboundAtMs=0L;}
                cancelHealthWatchdog();
                scheduleReconnect("Android control capability changed");
                return;
            }
            try{
                if(hidReady()!=advertisedHidReady){
                    // The durable resumed lease supports re-sharing on its existing socket.
                    // Do not reopen a new lease or carry a HID session across a disconnect.
                    if(!resumedSocket)throw new IllegalStateException("HID requires resumed lease");
                    sendShare(socket);
                }
                boolean queued=socket.send(new JSONObject().put("jsonrpc","2.0").put("method","ping").put("params",new JSONObject().put("client_ts",System.currentTimeMillis())).toString());
                if(!queued)throw new IllegalStateException("websocket send queue rejected heartbeat");
            }catch(Exception e){
                QuestShizukuSupport.setHidTransportReady(false);
                listener.onState("Executor heartbeat failed · reconnecting");
                try{socket.cancel();}catch(Exception ignored){}
                if(socket==ws){ws=null;connecting.set(false);protocolConnected=false;lastInboundAtMs=0L;}
                cancelHealthWatchdog();
                scheduleReconnect("Executor heartbeat failed");
            }
        },10,10,TimeUnit.SECONDS);
    }
    private synchronized void scheduleReconnect(String message){if(stopped.get())return;connecting.set(false);ScheduledFuture<?> f=reconnectFuture;if(f!=null&&!f.isDone())return;listener.onState(message+" · reconnecting");long delay=Math.min(30,1L<<Math.min(5,reconnectAttempt++));reconnectFuture=timer.schedule(()->{synchronized(ProtocolClient.this){reconnectFuture=null;}connect();},delay,TimeUnit.SECONDS);}
}
