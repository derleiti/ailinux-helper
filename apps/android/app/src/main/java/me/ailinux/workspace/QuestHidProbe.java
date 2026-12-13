package me.ailinux.workspace;

import android.content.Context;
import android.os.SystemClock;
import android.os.Build;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import org.json.JSONObject;

import java.io.File;
import java.io.FileDescriptor;

/**
 * Non-mutating native HID capability probe in the Helper's own application
 * sandbox. Never invokes adb, su, an elevated service, or a shell command.
 * Opening and closing a descriptor does not create an input device or emit
 * reports. A successful open is only a prerequisite for a future backend.
 */
final class QuestHidProbe {
    enum Access { OPENABLE, DENIED, MISSING, UNAVAILABLE, UNTESTED }

    private static final long CACHE_MS = 60_000L;
    private static Snapshot cached;
    private static long checkedAt;

    private QuestHidProbe() { }

    static synchronized Snapshot inspect(Context context, boolean force) {
        if (!HelperEdition.isQuest(context.getPackageName())) {
            return new Snapshot(Access.UNTESTED, Access.UNTESTED, false);
        }
        long now = SystemClock.elapsedRealtime();
        if (!force && cached != null && now - checkedAt < CACHE_MS) return cached;
        cached = new Snapshot(probe("/dev/uhid"), probe("/dev/uinput"),
                new File("/system/bin/hid").isFile());
        checkedAt = SystemClock.elapsedRealtime();
        return cached;
    }

    private static Access probe(String path) {
        FileDescriptor fd = null;
        try {
            int flags = OsConstants.O_RDWR | OsConstants.O_NONBLOCK;
            if (Build.VERSION.SDK_INT >= 27) flags |= OsConstants.O_CLOEXEC;
            fd = Os.open(path, flags, 0);
            return Access.OPENABLE;
        } catch (ErrnoException e) {
            if (e.errno == OsConstants.EACCES || e.errno == OsConstants.EPERM)
                return Access.DENIED;
            if (e.errno == OsConstants.ENOENT || e.errno == OsConstants.ENODEV
                    || e.errno == OsConstants.ENXIO) return Access.MISSING;
            return Access.UNAVAILABLE;
        } catch (SecurityException e) {
            return Access.DENIED;
        } finally {
            if (fd != null) {
                try { Os.close(fd); } catch (ErrnoException ignored) { }
            }
        }
    }

    static final class Snapshot {
        final Access uhid, uinput;
        final boolean hidCommandPresent;

        Snapshot(Access uhid, Access uinput, boolean hidCommandPresent) {
            this.uhid = uhid;
            this.uinput = uinput;
            this.hidCommandPresent = hidCommandPresent;
        }

        boolean directDriverOpenable() {
            return uhid == Access.OPENABLE || uinput == Access.OPENABLE;
        }

        String status() {
            if (directDriverOpenable()) return "driver_openable_backend_not_implemented";
            if (uhid == Access.DENIED || uinput == Access.DENIED) return "app_permission_denied";
            if (uhid == Access.MISSING && uinput == Access.MISSING) return "driver_missing";
            if (uhid == Access.UNTESTED && uinput == Access.UNTESTED) return "not_tested";
            return "driver_unavailable";
        }

        String summary() {
            return "UHID: " + uhid + " · uinput: " + uinput
                    + "\n" + status() + "\nNo HID input is enabled by this diagnostic.";
        }

        JSONObject toJson() throws Exception {
            return new JSONObject()
                    .put("probe_context", "helper_app_sandbox")
                    .put("uhid_access", uhid.name().toLowerCase(java.util.Locale.ROOT))
                    .put("uinput_access", uinput.name().toLowerCase(java.util.Locale.ROOT))
                    .put("hid_command_present", hidCommandPresent)
                    .put("direct_driver_openable", directDriverOpenable())
                    .put("hid_input_ready", false)
                    .put("status", status());
        }
    }
}
