package me.ailinux.workspace;

import android.os.Process;
import org.json.JSONObject;
import java.io.File;
import java.util.Locale;

/** Short-lived Shizuku UserService, invoked only by a local user action. */
public final class QuestHidDiagnosticService extends IQuestHidDiagnostic.Stub {
    public QuestHidDiagnosticService() { }

    @Override public String inspect() {
        if (Process.myUid() != 2000) return "{\"status\":\"unsupported_service_identity\",\"hid_input_ready\":false}";
        try {
            QuestHidProbe.Access uhid = QuestHidProbe.probe("/dev/uhid");
            QuestHidProbe.Access uinput = QuestHidProbe.probe("/dev/uinput");
            return new JSONObject().put("probe_context", "shizuku_shell_user_service")
                    .put("uid", Process.myUid())
                    .put("uhid_access", uhid.name().toLowerCase(Locale.ROOT))
                    .put("uinput_access", uinput.name().toLowerCase(Locale.ROOT))
                    .put("hid_command_present", new File("/system/bin/hid").isFile())
                    .put("direct_driver_openable", uhid == QuestHidProbe.Access.OPENABLE
                            || uinput == QuestHidProbe.Access.OPENABLE)
                    .put("hid_input_ready", false).toString();
        } catch (Exception e) {
            return "{\"status\":\"diagnostic_failed\",\"hid_input_ready\":false}";
        }
    }

    @Override public void destroy() { System.exit(0); }
}
