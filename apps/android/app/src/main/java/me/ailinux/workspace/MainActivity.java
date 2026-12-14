package me.ailinux.workspace;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.Locale;
import androidx.core.content.ContextCompat;

public class MainActivity extends Activity {
    static final String EXTRA_REAUTHORIZE_SCREEN="reauthorize_screen";
    private static final int PICK_TREE=2401,NOTIFY=2402,TERMUX_PERM=2403,SCREEN_CAPTURE=2404,BACKGROUND_PROMPT_VERSION=13; private static final String PREFS="helper_onboarding",PREF_BG_VERSION="background_permission_prompt_version"; private StateStore state; private TextView status,folder,terminalHint,visionStatus; private EditText pair,reportMessage; private TextView shareIdStatus; private Button copyShareId,generateShareId,reconnectShareId,cancelShareId; private ProgressBar shareIdSpinner; private TextView shareIdProgress; private ImageView shareQr; private String renderedQrCode=""; private final Handler shareIdUiHandler=new Handler(Looper.getMainLooper()); private final Runnable shareIdUiTick=new Runnable(){@Override public void run(){refreshShareIdUi();shareIdUiHandler.postDelayed(this,1000L);}}; private CheckBox write,terminal,resourceAdvertise,remoteCompute,screenObserve,clipboardRead,clipboardWrite,computerControl,questAppLaunch; private TermuxShell shell; private String lastTransportState=""; private boolean updatingUi=false,screenPermissionPending=false;
    private final BroadcastReceiver receiver=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            String value=i.getStringExtra("state");
            if(value!=null&&!value.equals(lastTransportState)){
                lastTransportState=value;status.setText(value);
            }
            // The durable store is authoritative, not a possibly delayed
            // broadcast carrying a previous pairing ID.
            refresh();
        }
    };
    @Override public void onCreate(Bundle b){super.onCreate(b);BugReporter.install(this);state=new StateStore(this);buildUi();handleIntent(getIntent());refresh();BugReporter.log("activity_created","ready");beginFirstStartPermissions();AutoUpdater.check(this);}
    private void beginFirstStartPermissions(){if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFY);return;}maybeAskBackgroundPermission();}
    @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] grantResults){super.onRequestPermissionsResult(requestCode,permissions,grantResults);if(requestCode==NOTIFY){maybeAskBackgroundPermission();return;}if(requestCode==TERMUX_PERM){boolean granted=grantResults!=null&&grantResults.length>0&&grantResults[0]==PackageManager.PERMISSION_GRANTED;state.setShellReleased(granted);if(terminal!=null)terminal.setChecked(granted);refreshTerminalHint();status.setText(granted?"Local Termux access enabled. It remains private to this device.":"Termux RUN_COMMAND permission denied; local Termux stays closed.");}}
    private void maybeAskBackgroundPermission(){if(HelperEdition.isQuest(getPackageName())||Build.VERSION.SDK_INT<23)return;android.content.SharedPreferences prefs=getSharedPreferences(PREFS,MODE_PRIVATE);if(batteryExempt()){prefs.edit().putInt(PREF_BG_VERSION,BACKGROUND_PROMPT_VERSION).apply();return;}if(prefs.getInt(PREF_BG_VERSION,0)>=BACKGROUND_PROMPT_VERSION)return;new AlertDialog.Builder(this).setTitle("Keep AILinux Helper connected?").setMessage("Android can pause the local MCP executor when the screen is off. Allow persistent background operation so paired workspaces stay reachable while the phone is idle. Android will show the system confirmation next.").setCancelable(false).setNegativeButton("Not now",(d,w)->prefs.edit().putInt(PREF_BG_VERSION,BACKGROUND_PROMPT_VERSION).apply()).setPositiveButton("Allow",(d,w)->{if(requestBatteryExemption())prefs.edit().putInt(PREF_BG_VERSION,BACKGROUND_PROMPT_VERSION).apply();}).show();}
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);handleIntent(intent);}
    @Override protected void onResume(){super.onResume();QuestAppRuntime.resumed(this);AutoUpdater.resume(this);ContextCompat.registerReceiver(this,receiver,new IntentFilter("me.ailinux.workspace.STATE"),ContextCompat.RECEIVER_NOT_EXPORTED);refresh();shareIdUiHandler.removeCallbacks(shareIdUiTick);shareIdUiHandler.postDelayed(shareIdUiTick,1000L);String serviceStatus=WorkspaceService.currentStatus();if(!serviceStatus.isEmpty()){lastTransportState=serviceStatus;status.setText(serviceStatus);}}
    @Override public void onTopResumedActivityChanged(boolean isTopResumedActivity){super.onTopResumedActivityChanged(isTopResumedActivity);QuestAppRuntime.topResumedChanged(this,isTopResumedActivity);}
    @Override public void onWindowFocusChanged(boolean hasFocus){super.onWindowFocusChanged(hasFocus);QuestAppRuntime.windowFocusChanged(this,hasFocus);}
    @Override protected void onPause(){shareIdUiHandler.removeCallbacks(shareIdUiTick);if(pair!=null)showPairCode("",true);updateShareQr("");QuestAppRuntime.paused(this);try{unregisterReceiver(receiver);}catch(Exception ignored){}super.onPause();}
    private TextView text(String value,int color){TextView v=new TextView(this);v.setText(value);v.setTextColor(color);v.setTextSize(16);v.setPadding(0,8,0,8);return v;}
    private void buildUi(){ScrollView scroll=new ScrollView(this);LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);l.setPadding(40,40,40,40);scroll.addView(l);TextView badge=text("AILinux · TriForce MCP",0xff79c0ff);l.addView(badge);TextView title=text(HelperEdition.label(getPackageName()),Color.WHITE);title.setTextSize(30);title.setTypeface(Typeface.DEFAULT,Typeface.BOLD);l.addView(title);TextView desc=text("The selected folder stays on this device. Native Android routes local shares directly through the foreground MCP executor, independent from browser tab idle/suspension.",0xffb8c1cc);desc.setPadding(0,8,0,24);l.addView(desc);if(HelperEdition.isQuest(getPackageName()))l.addView(text("Quest 3 / 3S developer preview. Display capture and device control require actual Horizon OS support and explicit consent. Updates are installed manually.",0xff8b949e));TextView h1=text("1 · Share workspace",Color.WHITE);h1.setTextSize(21);h1.setTypeface(Typeface.DEFAULT,Typeface.BOLD);l.addView(h1);folder=text("",0xffb8c1cc);l.addView(folder);Button choose=button("Choose local folder");choose.setOnClickListener(v->chooseFolder());l.addView(choose);Button clearWorkspace=button("Stop sharing workspace");clearWorkspace.setOnClickListener(v->clearWorkspaceShare());l.addView(clearWorkspace);write=new CheckBox(this);write.setText("Read / Write mode");write.setTextColor(Color.WHITE);write.setChecked("write".equals(state.mode()));write.setOnCheckedChangeListener((b,checked)->{if(!updatingUi){state.setMode(checked?"write":"read_only");rebindShare("Workspace mode saved");}});l.addView(write);screenObserve=new CheckBox(this);screenObserve.setText("Share display / vision observation");screenObserve.setTextColor(Color.WHITE);screenObserve.setChecked(state.screenObserve());screenObserve.setOnCheckedChangeListener((b,checked)->{if(!updatingUi)onScreenObserveToggle(checked);});l.addView(screenObserve);visionStatus=text("",0xff8b949e);l.addView(visionStatus);clipboardRead=new CheckBox(this);clipboardRead.setText("Share clipboard read");clipboardRead.setTextColor(Color.WHITE);clipboardRead.setChecked(state.clipboardRead());clipboardRead.setOnCheckedChangeListener((b,checked)->{if(!updatingUi){state.setClipboardRead(checked);rebindShare("Clipboard read grant updated · rebinding share…");}});l.addView(clipboardRead);clipboardWrite=new CheckBox(this);clipboardWrite.setText("Share clipboard write");clipboardWrite.setTextColor(Color.WHITE);clipboardWrite.setChecked(state.clipboardWrite());clipboardWrite.setOnCheckedChangeListener((b,checked)->{if(!updatingUi){state.setClipboardWrite(checked);rebindShare("Clipboard write grant updated · rebinding share…");}});l.addView(clipboardWrite);computerControl=new CheckBox(this);computerControl.setText("Allow remote device control (tap / swipe / text / navigation)");computerControl.setTextColor(Color.WHITE);computerControl.setChecked(state.computerControl());computerControl.setOnCheckedChangeListener((b,checked)->{if(!updatingUi)onComputerControlToggle(checked);});l.addView(computerControl);Button accessibility=button("Open Android accessibility settings");accessibility.setOnClickListener(v->openAccessibilitySettings());l.addView(accessibility);if(HelperEdition.isQuest(getPackageName())){questAppLaunch=new CheckBox(this);questAppLaunch.setText("Allow remote Quest app listing and launch (active Helper panel only)");questAppLaunch.setTextColor(Color.WHITE);questAppLaunch.setChecked(QuestAppRuntime.isGranted(this));questAppLaunch.setOnCheckedChangeListener((b,checked)->{if(!updatingUi){QuestAppRuntime.setGranted(this,checked);rebindShare(checked?"Quest app launch granted · rebinding share…":"Quest app launch revoked · rebinding share…");}});l.addView(questAppLaunch);Button hidProbe=button("Check native HID mouse / keyboard support");TextView hidResult=text("HID driver access is not an input permission.",0xffb8c1cc);hidProbe.setOnClickListener(v->{hidProbe.setEnabled(false);hidResult.setText("Checking driver access in the Helper app sandbox…");new Thread(()->{String result;try{result=QuestHidProbe.inspect(getApplicationContext(),true).summary();}catch(Exception e){result="Native HID diagnostic unavailable";}final String message=result;runOnUiThread(()->{if(!isFinishing()&&!isDestroyed()){hidResult.setText(message);hidProbe.setEnabled(true);}});},"quest-hid-probe").start();});l.addView(hidProbe);l.addView(hidResult);QuestAppRuntime.addLaunchConfirmation(this,l);QuestShizukuSupport.addControls(this,l);}resourceAdvertise=new CheckBox(this);resourceAdvertise.setText("Advertise device CPU / RAM metadata");resourceAdvertise.setTextColor(Color.WHITE);resourceAdvertise.setChecked(state.resourceAdvertise());resourceAdvertise.setOnCheckedChangeListener((b,checked)->{if(!updatingUi){state.setResourceAdvertise(checked);rebindShare("Device resource setting saved");}});l.addView(resourceAdvertise);remoteCompute=new CheckBox(this);remoteCompute.setText("Request isolated TriForce Docker sandbox (internet + ~/workspace; phone shell stays private)");remoteCompute.setTextColor(Color.WHITE);remoteCompute.setChecked(state.remoteCompute());remoteCompute.setOnCheckedChangeListener((b,checked)->{if(!updatingUi){state.setRemoteCompute(checked);rebindShare("Remote compute setting saved");}});l.addView(remoteCompute);terminal=new CheckBox(this);terminal.setText("Enable local Termux special function (not shared to AI)");terminal.setTextColor(Color.WHITE);terminal.setChecked(state.shellReleased());terminal.setOnCheckedChangeListener((b,checked)->{if(!updatingUi)onTerminalToggle(checked);});l.addView(terminal);terminalHint=text("",0xff8b949e);terminalHint.setPadding(0,0,0,10);l.addView(terminalHint);refreshTerminalHint();TextView h2=text("2 · Share with AI",Color.WHITE);h2.setTextSize(21);h2.setTypeface(Typeface.DEFAULT,Typeface.BOLD);h2.setPadding(0,26,0,6);l.addView(h2);l.addView(text("Choose your settings first, then Generate new Share ID once. Settings and Live Vision remain separate from pairing. Reconnect uses the existing secure lease, never creates a new ID.",0xff8b949e));pair=new EditText(this);pair.setHint("One-time Share ID");pair.setSingleLine(true);pair.setSelectAllOnFocus(true);pair.setTextIsSelectable(true);pair.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);pair.setFocusable(false);pair.setCursorVisible(false);pair.setTextColor(Color.WHITE);pair.setHintTextColor(0xff8b949e);pair.setBackgroundColor(0xff161b22);pair.setPadding(20,16,20,16);l.addView(pair);shareIdStatus=text("",0xff8b949e);l.addView(shareIdStatus);shareQr=new ImageView(this);shareQr.setContentDescription("One-time Share ID QR");shareQr.setVisibility(View.GONE);l.addView(shareQr,new LinearLayout.LayoutParams(320,320));status=text("",0xff63d471);status.setPadding(0,8,0,8);l.addView(status);LinearLayout actions=new LinearLayout(this);actions.setOrientation(LinearLayout.HORIZONTAL);copyShareId=button("Copy Share ID");copyShareId.setOnClickListener(v->copyPairCode());actions.addView(copyShareId);l.addView(actions);generateShareId=button("Generate new Share ID");generateShareId.setOnClickListener(v->beginFreshPairing());l.addView(generateShareId);LinearLayout progressRow=new LinearLayout(this);progressRow.setGravity(Gravity.CENTER_VERTICAL);shareIdSpinner=new ProgressBar(this,null,android.R.attr.progressBarStyleSmall);shareIdSpinner.setIndeterminate(true);shareIdSpinner.setContentDescription("Share ID registration in progress");shareIdSpinner.setVisibility(View.GONE);progressRow.addView(shareIdSpinner);shareIdProgress=text("",0xff8b949e);shareIdProgress.setPadding(16,0,0,0);shareIdProgress.setVisibility(View.GONE);progressRow.addView(shareIdProgress,new LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1));l.addView(progressRow);cancelShareId=button("Cancel registration");cancelShareId.setVisibility(View.GONE);cancelShareId.setOnClickListener(v->cancelPairRegistration());l.addView(cancelShareId);reconnectShareId=button("Reconnect existing share");reconnectShareId.setOnClickListener(v->startExecutor(""));l.addView(reconnectShareId);Button stop=button("Disconnect and revoke lease");stop.setOnClickListener(v->startService(new Intent(this,WorkspaceService.class).setAction(WorkspaceService.ACTION_STOP)));l.addView(stop);Button battery=button("Allow persistent background connection");battery.setOnClickListener(v->requestBatteryExemption());l.addView(battery);Button web=button("Open api.ailinux.me/v1/mcp");web.setOnClickListener(v->startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://api.ailinux.me/v1/mcp"))));l.addView(web);addDiagnosticsUi(l);setContentView(scroll);scroll.setBackgroundColor(0xff0d1117);}
    private void addDiagnosticsUi(LinearLayout l){TextView h=text("3 · Diagnostics",Color.WHITE);h.setTextSize(21);h.setTypeface(Typeface.DEFAULT,Typeface.BOLD);h.setPadding(0,26,0,6);l.addView(h);l.addView(text("Crash and failed startup self-test reports contain only redacted AILinux Helper diagnostics. Workspace files, clipboard and screen content are never attached.",0xff8b949e));reportMessage=new EditText(this);reportMessage.setHint("What happened? (optional)");reportMessage.setTextColor(Color.WHITE);reportMessage.setHintTextColor(0xff8b949e);reportMessage.setMinLines(2);reportMessage.setMaxLines(5);reportMessage.setBackgroundColor(0xff161b22);reportMessage.setPadding(20,16,20,16);l.addView(reportMessage);Button submit=button("Submit diagnostics");submit.setOnClickListener(v->{String message=reportMessage.getText().toString().trim();submit.setEnabled(false);status.setText("Submitting redacted diagnostics…");BugReporter.submitManual(message,(ok,detail)->runOnUiThread(()->{submit.setEnabled(true);status.setText(detail);if(ok)reportMessage.setText("");}));});l.addView(submit);}
    private TermuxShell shell(){if(shell==null)shell=new TermuxShell(this,state);return shell;}
    private void onTerminalToggle(boolean checked){if(!checked){state.setShellReleased(false);refreshTerminalHint();status.setText("Local Termux access revoked. It is never advertised as a public share capability.");return;}if(!shell().termuxInstalled()){terminal.setChecked(false);state.setShellReleased(false);refreshTerminalHint();status.setText("Termux is not installed. Install the F-Droid/GitHub build, then retry.");return;}if(!shell().permissionGranted()){requestPermissions(new String[]{TermuxShell.PERMISSION_RUN_COMMAND},TERMUX_PERM);return;}state.setShellReleased(true);refreshTerminalHint();status.setText("Local Termux access enabled. It remains a device-local special function and is not advertised to the AI network.");}
    private void refreshTerminalHint(){if(terminalHint==null)return;terminalHint.setText("Shell backend: "+shell().detail()+" · workdir "+shell().workdir(state.tree()));}
    private void onComputerControlToggle(boolean checked){
        state.setComputerControl(checked);
        if(!checked){rebindShare("Remote device control revoked · rebinding share…");return;}
        if(!DeviceControlService.isReady()){
            status.setText("Enable AILinux Helper in Android Accessibility, then return here. Control is not shared until Android reports the service ready.");
            openAccessibilitySettings();
            return;
        }
        rebindShare("Remote device control granted · rebinding share…");
    }
    private void openAccessibilitySettings(){
        try{startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));}
        catch(Exception e){
            if(HelperEdition.isQuest(getPackageName())){
                state.setComputerControl(false);
                updatingUi=true;
                computerControl.setChecked(false);
                updatingUi=false;
                status.setText("Horizon OS does not expose Accessibility settings here. Device control is not shared.");
            }else status.setText("Open Android Settings → Accessibility → AILinux Helper.");
        }
    }
    private void onScreenObserveToggle(boolean checked){
        if(!checked){
            state.setScreenObserveWanted(false);
            state.setScreenActivationPending(false);
            state.setScreenObserve(false);
            if(WorkspaceService.isActive())sendServiceAction(new Intent(this,WorkspaceService.class).setAction(WorkspaceService.ACTION_DISABLE_SCREEN));
            status.setText("Display / vision observation revoked.");
            refresh();
            return;
        }
        if(state.screenObserve()||screenPermissionPending||state.screenActivationPending()){refresh();return;}
        MediaProjectionManager manager=(MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
        if(manager==null){refresh();status.setText("Android MediaProjection service is unavailable.");return;}
        state.setScreenObserveWanted(true);
        screenPermissionPending=true;
        status.setText("Confirm display sharing in the Android system dialog.");
        try{startActivityForResult(manager.createScreenCaptureIntent(),SCREEN_CAPTURE);}
        catch(RuntimeException e){
            screenPermissionPending=false;state.setScreenObserve(false);
            refresh();status.setText("Display sharing is unavailable: "+e.getClass().getSimpleName());
        }
    }
    private Button button(String text){Button b=new Button(this);b.setText(text);b.setAllCaps(false);return b;}
    private void showPairCode(String code,boolean force){if(code==null||code.isEmpty()){if(force)pair.setText("");return;}String current=pair.getText().toString();if(code.equals(current))return;if(!force&&(pair.hasFocus()||pair.hasSelection()||pair.getSelectionStart()!=pair.getSelectionEnd()))return;int start=pair.getSelectionStart(),end=pair.getSelectionEnd();pair.setText(code);if(start>=0&&end>=0){int n=code.length();pair.setSelection(Math.min(start,n),Math.min(end,n));}}
    private void refreshShareIdUi(){if(state==null||pair==null)return;boolean pending=state.pairGenerationPending();if(generateShareId!=null){generateShareId.setEnabled(!pending);generateShareId.setText(pending?"Registering Share ID…":"Generate new Share ID");}if(reconnectShareId!=null)reconnectShareId.setEnabled(!pending);if(cancelShareId!=null)cancelShareId.setVisibility(pending?View.VISIBLE:View.GONE);if(shareIdSpinner!=null)shareIdSpinner.setVisibility(pending?View.VISIBLE:View.GONE);if(shareIdProgress!=null){shareIdProgress.setText(state.pairProgressHint());shareIdProgress.setVisibility(pending?View.VISIBLE:View.GONE);}String code=state.visiblePairCode();showPairCode(code,true);if(copyShareId!=null)copyShareId.setEnabled(!code.isEmpty());if(shareIdStatus!=null){String label=state.pairStatusLabel();long left=state.pairRemainingSeconds();if(!code.isEmpty()&&left>=0)label+=" · "+String.format(Locale.ROOT,"%02d:%02d",left/60,left%60);shareIdStatus.setText(label);shareIdStatus.setTextColor(!code.isEmpty()?0xff63d471:label.contains("expired")||label.contains("invalid")?0xffff8182:0xff8b949e);}updateShareQr(code);}
    private void updateShareQr(String code){
        if(shareQr==null||code.equals(renderedQrCode))return;
        renderedQrCode=code;shareQr.setImageDrawable(null);shareQr.setVisibility(View.GONE);
        if(code.isEmpty())return;
        try{
            com.google.zxing.common.BitMatrix matrix=ShareQr.encode(code,320);
            android.graphics.Bitmap image=android.graphics.Bitmap.createBitmap(320,320,android.graphics.Bitmap.Config.ARGB_8888);
            int[] pixels=ShareQr.pixels(matrix);
            image.setPixels(pixels,0,320,0,0,320,320);shareQr.setImageBitmap(image);shareQr.setVisibility(View.VISIBLE);
        }catch(Exception e){BugReporter.log("share_qr_unavailable",e.getClass().getSimpleName());}
    }
    private void copyPairCode(){String code=state.visiblePairCode();if(code.isEmpty()){refreshShareIdUi();status.setText(state.pairStatusLabel());return;}ClipData clip=ClipData.newPlainText("AILinux Helper Share ID",code);PersistableBundle flags=new PersistableBundle();flags.putBoolean("android.content.extra.IS_SENSITIVE",true);clip.getDescription().setExtras(flags);((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(clip);status.setText("Share ID copied.");}
    private void pastePairCode(){android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);if(!cm.hasPrimaryClip()||cm.getPrimaryClip()==null||cm.getPrimaryClip().getItemCount()==0){status.setText("Clipboard has no pair code.");return;}CharSequence value=cm.getPrimaryClip().getItemAt(0).coerceToText(this);String code=value==null?"":value.toString().trim().toUpperCase(Locale.ROOT);pair.setText(code);pair.setSelection(code.length());if(!code.isEmpty())importPairCode(code);refresh();}
    private void chooseFolder(){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);try{startActivityForResult(i,PICK_TREE);}catch(RuntimeException e){status.setText("The system folder picker is unavailable: "+e.getClass().getSimpleName());}}
    private void clearWorkspaceShare(){if(state.setTree(null)){refresh();rebindShare("Workspace grant removed · rebinding existing share lease…");}else status.setText("No workspace is currently shared.");}
    private void sendServiceAction(Intent intent){
        if(Build.VERSION.SDK_INT>=26)startForegroundService(intent);else startService(intent);
    }
    private void rebindShare(String message){
        if(WorkspaceService.isActive()){
            sendServiceAction(new Intent(this,WorkspaceService.class).setAction(WorkspaceService.ACTION_REFRESH_SHARE));
        }
        lastTransportState=message;status.setText(message);
    }
    @SuppressLint("WrongConstant")
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){super.onActivityResult(requestCode,resultCode,data);if(requestCode==SCREEN_CAPTURE){screenPermissionPending=false;if(resultCode==RESULT_OK&&data!=null){state.setScreenObserveWanted(true);state.setScreenActivationPending(true);Intent i=new Intent(this,WorkspaceService.class).setAction(WorkspaceService.ACTION_ENABLE_SCREEN).putExtra(WorkspaceService.EXTRA_CAPTURE_RESULT,resultCode).putExtra(WorkspaceService.EXTRA_CAPTURE_DATA,data);try{sendServiceAction(i);status.setText("Starting user-approved display observation…");}catch(RuntimeException e){state.setScreenActivationPending(false);BugReporter.log("screen_service_start_failed",e.getClass().getSimpleName());status.setText("Display service could not start · retry sharing");}refresh();}else{if(!state.screenObserve())state.setScreenObserveWanted(false);refresh();status.setText("Display sharing was not granted.");}return;}if(requestCode==PICK_TREE&&resultCode==RESULT_OK&&data!=null&&data.getData()!=null){Uri uri=data.getData();int flags=data.getFlags()&(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);try{getContentResolver().takePersistableUriPermission(uri,flags);}catch(SecurityException e){status.setText("Persistent folder permission failed: "+e.getMessage());return;}state.setTree(uri);refresh();rebindShare("Workspace selection saved");}}
    private void handleIntent(Intent intent){if(intent==null)return;if(intent.getBooleanExtra(EXTRA_REAUTHORIZE_SCREEN,false)){intent.removeExtra(EXTRA_REAUTHORIZE_SCREEN);new Handler(Looper.getMainLooper()).post(()->onScreenObserveToggle(true));}if(intent.getData()==null)return;Uri u=intent.getData();String handoff="";if("ailinux-workspace".equals(u.getScheme())||"ailinux-helper".equals(u.getScheme())){String host=u.getHost()==null?"":u.getHost();String code=u.getQueryParameter("pair_code");if(code==null)code=u.getQueryParameter("code");if("handoff".equals(host))handoff=code==null?"":code;else if("pair".equals(host)&&code!=null)importPairCode(code);}else if("api.ailinux.me".equals(u.getHost())){String p=u.getQueryParameter("pair_code");if(p!=null)importPairCode(p);}refresh();if(handoff!=null&&!handoff.isEmpty())startExecutor(handoff);}
    private void importPairCode(String code){
        if(state.hasCredentials()&&!code.trim().equalsIgnoreCase(state.pairCode())){
            status.setText("An existing share is saved. Disconnect before importing another Share ID.");
            return;
        }
        state.setPairCode(code);
    }
    private boolean batteryExempt(){if(Build.VERSION.SDK_INT<23)return true;PowerManager pm=getSystemService(PowerManager.class);return pm!=null&&pm.isIgnoringBatteryOptimizations(getPackageName());}
    private boolean requestBatteryExemption(){if(Build.VERSION.SDK_INT<23){status.setText("Battery optimization restrictions do not apply on this Android version.");return true;}if(batteryExempt()){status.setText("Persistent background connection is already allowed by Android.");return true;}try{startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,Uri.parse("package:"+getPackageName())));status.setText("Confirm persistent background operation in the Android system dialog.");return true;}catch(Exception e){try{startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));status.setText("Select AILinux Helper and allow unrestricted background operation.");return true;}catch(Exception ignored){status.setText("Open Android Settings → Apps → AILinux Helper → Battery → Unrestricted.");return false;}}}
    private void beginFreshPairing(){
        // Keep locally selected grants for the new share; old queued Quest requests are invalidated.
        if(state.pairGenerationPending()){status.setText("Share ID registration is already running");return;}
        showPairCode("",true);
        state.markPairGenerating();refreshShareIdUi();
        Intent i=new Intent(this,WorkspaceService.class).setAction(WorkspaceService.ACTION_NEW_PAIR);
        try {
            sendServiceAction(i);
            lastTransportState="Requesting a new one-time Share ID…";status.setText(lastTransportState);
        } catch(RuntimeException e) {
            state.markPairUnconfirmed();
            BugReporter.log("pair_service_start_failed",e.getClass().getSimpleName());
            status.setText("Android could not start Helper ("+e.getClass().getSimpleName()+"). Settings retained.");
            refresh();
        }
    }
    private void cancelPairRegistration(){
        if(!state.pairGenerationPending())return;
        try{sendServiceAction(new Intent(this,WorkspaceService.class).setAction(WorkspaceService.ACTION_CANCEL_PAIR));}
        catch(RuntimeException e){status.setText("Could not cancel registration · try again");BugReporter.log("pair_cancel_failed",e.getClass().getSimpleName());}
    }
    private void startExecutor(String handoff){
        boolean hasHandoff=handoff!=null&&!handoff.isEmpty();
        if(!hasHandoff&&state.pairGenerationPending()){status.setText(state.pairProgressHint());return;}
        if(!hasHandoff&&!state.hasCredentials()){
            status.setText("No existing Share ID or lease. Choose settings, then Generate new Share ID.");
            return;
        }
        Intent i=new Intent(this,WorkspaceService.class).setAction(hasHandoff?WorkspaceService.ACTION_START:WorkspaceService.ACTION_RECONNECT);
        if(hasHandoff)i.putExtra(WorkspaceService.EXTRA_HANDOFF,handoff);
        sendServiceAction(i);
        lastTransportState="Connecting existing share…";status.setText(lastTransportState);
    }
    private void refresh(){Uri tree=state.tree();folder.setText(tree==null?"No folder shared":"Workspace: "+tree);refreshShareIdUi();updatingUi=true;write.setChecked("write".equals(state.mode()));if(screenObserve!=null)screenObserve.setChecked(state.screenObserve()||screenPermissionPending||state.screenActivationPending());
        if(visionStatus!=null)visionStatus.setText(state.screenObserve()?WorkspaceService.captureLabel()
                :state.screenActivationPending()?"Starting user-approved display observation"
                :screenPermissionPending?"Waiting for Android display permission"
                :state.screenObserveWanted()?"Vision needs system reauthorization · select the checkbox to restore"
                :"Vision is off");if(clipboardRead!=null)clipboardRead.setChecked(state.clipboardRead());if(clipboardWrite!=null)clipboardWrite.setChecked(state.clipboardWrite());if(computerControl!=null)computerControl.setChecked(state.computerControl());if(questAppLaunch!=null)questAppLaunch.setChecked(QuestAppRuntime.isGranted(this));if(resourceAdvertise!=null)resourceAdvertise.setChecked(state.resourceAdvertise());if(remoteCompute!=null)remoteCompute.setChecked(state.remoteCompute());if(terminal!=null){terminal.setChecked(state.shellReleased());refreshTerminalHint();}updatingUi=false;if(status.getText().length()==0)status.setText(tree==null?"Generate a Share ID. No folder or device capability is shared until you enable it.":(batteryExempt()?"Ready. Persistent background connection allowed.":"Ready. For reliable screen-off operation, allow the persistent background connection below."));}
}
