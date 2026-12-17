package me.ailinux.workspace;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.SystemClock;
import android.os.*;
import androidx.core.app.NotificationCompat;

public class WorkspaceService extends Service implements ProtocolClient.Listener {
    public static final String ACTION_START="me.ailinux.workspace.START",ACTION_RECONNECT="me.ailinux.workspace.RECONNECT",ACTION_REFRESH_SHARE="me.ailinux.workspace.REFRESH_SHARE",ACTION_NEW_PAIR="me.ailinux.workspace.NEW_PAIR",ACTION_CANCEL_PAIR="me.ailinux.workspace.CANCEL_PAIR",ACTION_ENABLE_SCREEN="me.ailinux.workspace.ENABLE_SCREEN",ACTION_DISABLE_SCREEN="me.ailinux.workspace.DISABLE_SCREEN",ACTION_STOP="me.ailinux.workspace.STOP",ACTION_STOP_HID="me.ailinux.workspace.STOP_HID",EXTRA_HANDOFF="handoff_code",EXTRA_CAPTURE_RESULT="capture_result",EXTRA_CAPTURE_DATA="capture_data";
    private static final String CHANNEL="workspace_executor";
    private static final int RECOVERY_REQUEST=8607;
    private static final long RECOVERY_INTERVAL_MS=10*60*1000L;
    private static volatile boolean active=false;
    private static volatile String currentStatus="";
    private static volatile ScreenCapture activeCapture;
    private ProtocolClient client;
    private static volatile ProtocolClient activeQuestClient;
    private ScreenCapture screenCapture;
    private StateStore state;
    private PowerManager.WakeLock wakeLock;
    private int foregroundTypes = -1;
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;

    // Main-thread interlock before any executor, capture or reconnect initialization.
    static Runnable beforeExecutorStart;

    @Override public void onCreate(){
        super.onCreate();
        if (beforeExecutorStart != null) beforeExecutorStart.run();
        active=true;
        currentStatus="Starting Helper…";
        createChannel();
        state=new StateStore(this);
        BugReporter.log("workspace_service_created","executor_wanted="+state.executorWanted()
                +" display_wanted="+state.screenObserveWanted());
        screenCapture=new ScreenCapture(this,()->new Handler(Looper.getMainLooper()).post(()->{
            // The callback can be queued while a newer local projection starts.
            if(activeCapture!=screenCapture || (screenCapture!=null&&screenCapture.isReady()))return;
            state.setScreenObserve(false);
            PowerManager power=getSystemService(PowerManager.class);
            KeyguardManager keyguard=getSystemService(KeyguardManager.class);
            BugReporter.log("capture_os_revoked","interactive="+(power!=null&&power.isInteractive())
                    +" locked="+(keyguard!=null&&(keyguard.isKeyguardLocked()||keyguard.isDeviceLocked())));
            if(client!=null)client.refreshShare();
            updateForeground("Display permission needs renewal",false);
            onState("Display observation stopped by Android · restore vision when ready");
            if(!state.executorWanted()&&!state.screenActivationPending()&&!screenCapture.isReady()){
                releaseWakeLock();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            }
        }),()->new Handler(Looper.getMainLooper()).post(()->{
            if(activeCapture!=screenCapture||!screenCapture.isReady())return;
            if(client!=null)client.refreshShare();
            onState(screenCapture.captureLabel());
        }));
        activeCapture=screenCapture;
        client=new ProtocolClient(this,this,screenCapture);
        if(HelperEdition.isQuest(getPackageName()))activeQuestClient=client;
        connectivityManager=getSystemService(ConnectivityManager.class);
        if(connectivityManager!=null){
            networkCallback=new ConnectivityManager.NetworkCallback(){
                @Override public void onAvailable(Network network){if(client!=null)client.onNetworkAvailable();}
                @Override public void onLost(Network network){if(client!=null)client.onNetworkLost();}
            };
            try{connectivityManager.registerDefaultNetworkCallback(networkCallback);}catch(Exception ignored){}
        }
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId){
        String action=intent==null?ACTION_START:intent.getAction();
        if(ACTION_STOP.equals(action)){
            state.setExecutorWanted(false);
            cancelRecoveryAlarm(this);
            if(client!=null)client.stop(true);
            if(screenCapture!=null)screenCapture.stop();
            state.setScreenObserveWanted(false);
            state.setScreenActivationPending(false);
            state.setScreenObserve(false);
            releaseWakeLock();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        if(ACTION_STOP_HID.equals(action)){
            QuestShizukuSupport.stopHid();
            if(client!=null)client.refreshShare();
            onState("Virtual HID stopped locally");
            return keepOrStop(startId);
        }
        String handoff=intent==null?null:intent.getStringExtra(EXTRA_HANDOFF);
        boolean fresh=ACTION_NEW_PAIR.equals(action);
        boolean reconnect=ACTION_RECONNECT.equals(action)||ACTION_START.equals(action);
        if(fresh||(handoff!=null&&!handoff.isEmpty())||(reconnect&&state.hasCredentials())){
            state.setExecutorWanted(true);
        }else if(reconnect&&!state.hasCredentials()&&!client.isCreatingId()){
            // Local capture alone is not consent to create a share.
            if(!state.hasStoredCredentials())state.setExecutorWanted(false);
        }
        if(state.executorWanted())scheduleRecoveryAlarm(this,RECOVERY_INTERVAL_MS);
        else cancelRecoveryAlarm(this);
        acquireWakeLock();

        // Never drop the mediaProjection foreground-service type during
        // settings refresh, reconnect or Generate new Share ID.
        updateForeground("Applying Helper settings…",screenCapture!=null&&screenCapture.isReady());

        if(ACTION_ENABLE_SCREEN.equals(action)){
            // A queued projection result is not consent after local revocation.
            if(!state.screenObserveWanted()){
                state.setScreenActivationPending(false);
                onState("Display observation revoked");
                return keepOrStop(startId);
            }
            int result=intent==null?Activity.RESULT_CANCELED:intent.getIntExtra(EXTRA_CAPTURE_RESULT,Activity.RESULT_CANCELED);
            Intent data=Build.VERSION.SDK_INT>=33?intent.getParcelableExtra(EXTRA_CAPTURE_DATA,Intent.class):intent.getParcelableExtra(EXTRA_CAPTURE_DATA);
            try{
                if(!screenCapture.isReady()){
                    if(result!=Activity.RESULT_OK||data==null)throw new IllegalStateException("Display permission missing");
                    updateForeground("Display observation active",true);
                    screenCapture.start(result,data);
                }
                state.setScreenObserve(screenCapture.isReady());
                state.setScreenActivationPending(false);
                if(state.executorWanted()){
                    onState("Display ready locally · updating existing share");
                    client.startOrRefresh();
                }else{
                    client.refreshShare();
                    onState("Display ready locally · generate a Share ID when you are ready");
                }
            }catch(Exception e){
                state.setScreenActivationPending(false);
                state.setScreenObserve(false);
                screenCapture.stop();
                updateForeground("Display permission needs renewal",false);
                client.refreshShare();
                onState("Display sharing failed · "+e.getClass().getSimpleName());
            }
            return keepOrStop(startId);
        }

        if(ACTION_DISABLE_SCREEN.equals(action)){
            state.setScreenObserveWanted(false);
            state.setScreenActivationPending(false);
            state.setScreenObserve(false);
            screenCapture.stop();
            updateForeground("Workspace executor active",false);
            client.refreshShare();
            onState("Display / vision observation revoked");
            return keepOrStop(startId);
        }

        if(ACTION_REFRESH_SHARE.equals(action)){
            client.refreshShare();
            return keepOrStop(startId);
        }

        if(ACTION_CANCEL_PAIR.equals(action)){
            if(client.cancelPendingPairing()){
                state.setExecutorWanted(false);
                cancelRecoveryAlarm(this);
                onState("Share ID registration cancelled · settings and display retained");
            }
            return keepOrStop(startId);
        }

        if(fresh){
            client.startNewPairing();
            return START_STICKY;
        }
        if(handoff!=null&&!handoff.isEmpty()){
            client.startHandoff(handoff);
            return START_STICKY;
        }
        if(state.executorWanted())client.startOrRefresh();
        else onState("Settings saved · tap Generate new Share ID to pair");
        return keepOrStop(startId);
    }

    private int keepOrStop(int startId){
        if(state.executorWanted()||(screenCapture!=null&&screenCapture.isReady()))return START_STICKY;
        releaseWakeLock();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelfResult(startId);
        return START_NOT_STICKY;
    }

    @Override public void onTaskRemoved(Intent rootIntent){
        if(client!=null&&state!=null&&state.executorWanted())client.onNetworkAvailable();
        if(state!=null&&state.executorWanted())scheduleRecoveryAlarm(this,5000L);
        super.onTaskRemoved(rootIntent);
    }

    @Override public void onDestroy(){
        BugReporter.log("workspace_service_destroyed","capture_ready="+(screenCapture!=null&&screenCapture.isReady())
                +" executor_wanted="+(state!=null&&state.executorWanted()));
        active=false;
        currentStatus="";
        activeCapture=null;
        if(activeQuestClient==client)activeQuestClient=null;
        if(state!=null&&state.executorWanted())scheduleRecoveryAlarm(this,5000L);
        if(connectivityManager!=null&&networkCallback!=null){try{connectivityManager.unregisterNetworkCallback(networkCallback);}catch(Exception ignored){}}
        if(client!=null)client.stop(false);
        if(screenCapture!=null)screenCapture.shutdown();
        if(state!=null){state.setScreenActivationPending(false);state.setScreenObserve(false);}
        releaseWakeLock();
        super.onDestroy();
    }
    static void refreshQuestCapabilities(){
        ProtocolClient target=activeQuestClient;
        if(target!=null)new Handler(Looper.getMainLooper()).post(()->{
            if(activeQuestClient==target)target.refreshQuestCapabilities();
        });
    }
    static String questCapabilitySummary(){
        ProtocolClient target=activeQuestClient;
        return target==null?"No active Quest workspace connection":target.questCapabilitySummary();
    }
    static boolean isActive(){return active;}
    static String currentStatus(){return active?currentStatus:"";}
    static boolean isVisionActive(){ScreenCapture capture=activeCapture;return active&&capture!=null&&capture.isVisionActive();}
    static String captureLabel(){ScreenCapture capture=activeCapture;return capture==null?"Display not authorized":capture.captureLabel();}
    static void scheduleRecoveryAlarm(Context context,long delayMs){
        AlarmManager alarms=(AlarmManager)context.getSystemService(Context.ALARM_SERVICE);
        if(alarms==null)return;
        Intent wake=new Intent(context,RecoveryReceiver.class).setAction(RecoveryReceiver.ACTION_RECOVER);
        PendingIntent pi=PendingIntent.getBroadcast(context,RECOVERY_REQUEST,wake,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        long at=SystemClock.elapsedRealtime()+Math.max(5000L,delayMs);
        if(Build.VERSION.SDK_INT>=23)alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,at,pi);
        else alarms.set(AlarmManager.ELAPSED_REALTIME_WAKEUP,at,pi);
    }
    static void cancelRecoveryAlarm(Context context){
        AlarmManager alarms=(AlarmManager)context.getSystemService(Context.ALARM_SERVICE);
        if(alarms==null)return;
        Intent wake=new Intent(context,RecoveryReceiver.class).setAction(RecoveryReceiver.ACTION_RECOVER);
        PendingIntent pi=PendingIntent.getBroadcast(context,RECOVERY_REQUEST,wake,PendingIntent.FLAG_NO_CREATE|PendingIntent.FLAG_IMMUTABLE);
        if(pi!=null){alarms.cancel(pi);pi.cancel();}
    }

    @Override public IBinder onBind(Intent intent){return null;}
    @Override public void onState(String value){if(!active||activeCapture!=screenCapture)return;currentStatus=value;BugReporter.log("workspace_state",value);getSystemService(NotificationManager.class).notify(8606,notification(value));sendBroadcast(new Intent("me.ailinux.workspace.STATE").setPackage(getPackageName()).putExtra("state",value));}
    @Override public void onResumeToken(String token){}
    // P0: the pairing credential must never reach the notification shade. A
    // notification is mirrored to the lock screen, Notification History and
    // (on many OEM builds) the system log, so anyone with a glance at the
    // device could claim the workspace. The state broadcast is only a wakeup;
    // the UI reads the acknowledged ID from the encrypted local store.
    @Override public void onPairCode(String code){
        if(!active||activeCapture!=screenCapture)return;
        sendBroadcast(new Intent("me.ailinux.workspace.STATE").setPackage(getPackageName()));
        boolean ready=code!=null&&!code.trim().isEmpty();
        getSystemService(NotificationManager.class).notify(8606,notification(ready?"Share ID ready · open the app":"Waiting for AI claim or existing lease confirmation"));
    }

    private void updateForeground(String text,boolean mediaProjection){
        Notification n=notification(text);
        int types=0;
        if(Build.VERSION.SDK_INT>=29&&mediaProjection)types|=ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
        if(Build.VERSION.SDK_INT>=34)types|=ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
        // Notification-only updates must not re-promote the already-running capture service.
        if(foregroundTypes==types){
            getSystemService(NotificationManager.class).notify(8606,n);
            return;
        }
        if(Build.VERSION.SDK_INT>=29)startForeground(8606,n,types);
        else startForeground(8606,n);
        foregroundTypes=types;
        BugReporter.log("workspace_foreground_types","types="+types);
    }

    private void acquireWakeLock(){
        if(wakeLock!=null&&wakeLock.isHeld())return;
        PowerManager pm=getSystemService(PowerManager.class);
        if(pm==null)return;
        wakeLock=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,getPackageName()+":workspace-executor");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire();
    }
    private void releaseWakeLock(){if(wakeLock!=null&&wakeLock.isHeld()){try{wakeLock.release();}catch(Exception ignored){}}wakeLock=null;}

    private Intent launcherIntent(){
        Intent intent=getPackageManager().getLaunchIntentForPackage(getPackageName());
        if(intent==null)intent=new Intent(this,MainActivity.class);
        return intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    private Notification notification(String text){
        Intent open=launcherIntent();
        PendingIntent pi=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Intent reconnect=new Intent(this,WorkspaceService.class).setAction(ACTION_RECONNECT);
        PendingIntent ri=PendingIntent.getService(this,2,reconnect,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Intent stop=new Intent(this,WorkspaceService.class).setAction(ACTION_STOP);
        PendingIntent si=PendingIntent.getService(this,1,stop,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        boolean displayAuthorized=screenCapture!=null&&screenCapture.isReady();
        String notificationText=displayAuthorized?text+"\n"+screenCapture.captureLabel():text;
        NotificationCompat.Builder builder=new NotificationCompat.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.stat_sys_upload_done).setContentTitle("AILinux Helper · Workspace").setContentText(notificationText).setStyle(new NotificationCompat.BigTextStyle().bigText(notificationText)).setCategory(NotificationCompat.CATEGORY_SERVICE).setOnlyAlertOnce(true).setOngoing(true).setContentIntent(pi);
        if(displayAuthorized){
            Intent stopDisplay=new Intent(this,WorkspaceService.class).setAction(ACTION_DISABLE_SCREEN);
            PendingIntent di=PendingIntent.getService(this,5,stopDisplay,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(0,"STOP DISPLAY",di);
        }else builder.addAction(0,"Open",pi);
        if(HelperEdition.isQuest(getPackageName())){
            Intent stopHid=new Intent(this,WorkspaceService.class).setAction(ACTION_STOP_HID);
            PendingIntent hi=PendingIntent.getService(this,4,stopHid,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(0,"STOP HID",hi);
        }else if(!displayAuthorized)builder.addAction(0,"Reconnect",ri);
        if(state!=null&&state.screenObserveWanted()&&(screenCapture==null||!screenCapture.isReady())){
            Intent restore=new Intent(launcherIntent()).putExtra(MainActivity.EXTRA_REAUTHORIZE_SCREEN,true);
            PendingIntent vi=PendingIntent.getActivity(this,3,restore,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(0,"Restore vision",vi);
        }
        return builder.addAction(0,"Disconnect",si).build();
    }
    private void createChannel(){if(Build.VERSION.SDK_INT>=26){NotificationChannel c=new NotificationChannel(CHANNEL,"AILinux Helper Executor",NotificationManager.IMPORTANCE_LOW);c.setDescription("Persistent local MCP workspace connection");getSystemService(NotificationManager.class).createNotificationChannel(c);}}
}
