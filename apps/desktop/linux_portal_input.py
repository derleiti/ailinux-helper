#!/usr/bin/env python3
"""Long-lived XDG RemoteDesktop input bridge for AILinux Helper.

JSON lines on stdin -> JSON lines on stdout.  The XDG portal owns the actual
permission prompt and session; the helper never opens /dev/uinput directly.
"""
import json
import math
import os
import signal
import sys
import time
import uuid

BUS_NAME = "org.freedesktop.portal.Desktop"
OBJ_PATH = "/org/freedesktop/portal/desktop"
IFACE = "org.freedesktop.portal.RemoteDesktop"
REQUEST_IFACE = "org.freedesktop.portal.Request"
SESSION_IFACE = "org.freedesktop.portal.Session"
DEVICE_KEYBOARD = 1
DEVICE_POINTER = 2
STATE_RELEASED = 0
STATE_PRESSED = 1
BTN = {"left": 0x110, "right": 0x111, "middle": 0x112}
KEYSYM = {
    "enter": 0xFF0D, "return": 0xFF0D, "escape": 0xFF1B, "esc": 0xFF1B,
    "tab": 0xFF09, "space": 0x20, "backspace": 0xFF08, "delete": 0xFFFF,
    "left": 0xFF51, "up": 0xFF52, "right": 0xFF53, "down": 0xFF54,
    "home": 0xFF50, "end": 0xFF57, "pageup": 0xFF55, "pagedown": 0xFF56,
}

# Initialized only by the bridge entry point, so input translation is testable
# without connecting to a real desktop or requesting portal consent.
dbus = GLib = bus = portal = None
session_handle = None

MODIFIERS = {
    "ctrl": 0xFFE3, "control": 0xFFE3, "control_l": 0xFFE3,
    "ctrl_l": 0xFFE3, "control_r": 0xFFE4, "ctrl_r": 0xFFE4,
    "shift": 0xFFE1, "shift_l": 0xFFE1, "shift_r": 0xFFE2,
    "alt": 0xFFE9, "alt_l": 0xFFE9, "alt_r": 0xFFEA,
    "super": 0xFFEB, "super_l": 0xFFEB, "super_r": 0xFFEC,
    "meta": 0xFFEB, "win": 0xFFEB,
}


def key_sequence(keys):
    if not isinstance(keys, list) or not 1 <= len(keys) <= 16:
        raise ValueError("keys must contain 1 to 16 key names")
    names = []
    for key in keys:
        if not isinstance(key, str) or not key:
            raise ValueError("invalid key name")
        names.extend(key.split("+") if len(key) > 1 and "+" in key else [key])
    if len(names) > 16:
        raise ValueError("too many key names")
    result = []
    for name in names:
        alias = name.lower()
        if alias in MODIFIERS:
            result.append((MODIFIERS[alias], True))
        elif alias in KEYSYM:
            result.append((KEYSYM[alias], False))
        elif len(name) == 1:
            cp = ord(name)
            result.append((cp if cp <= 0xFF else 0x01000000 | cp, False))
        else:
            raise ValueError(f"unsupported key: {name}")
    return result


def send_keys(keys):
    sequence = key_sequence(keys)  # Validate the entire sequence before emitting input.
    handle = ensure_session()
    held = []
    failed = False
    try:
        for ks, modifier in sequence:
            if modifier and ks in held:
                continue
            held.append(ks)
            key_event(ks, STATE_PRESSED, handle=handle)
            if not modifier:
                key_event(ks, STATE_RELEASED, handle=handle)
                held.pop()
    except BaseException:
        failed = True
        raise
    finally:
        # Release only on the already-authorized session, never reopen consent.
        release_error = None
        for ks in reversed(held):
            try:
                key_event(ks, STATE_RELEASED, handle=handle)
            except Exception as exc:
                if release_error is None:
                    release_error = exc
        if release_error is not None and not failed:
            raise release_error


def scroll_delta(value):
    if isinstance(value, bool):
        raise ValueError("invalid scroll delta")
    delta = float(value)
    if not math.isfinite(delta):
        raise ValueError("invalid scroll delta")
    return max(-10000.0, min(10000.0, delta))



def token(prefix):
    return f"ailinux_{prefix}_{uuid.uuid4().hex[:16]}"


def request_call(method, args, options, timeout=90):
    """Call an XDG portal request and synchronously await its Response signal."""
    holder = {"done": False, "response": 2, "results": {}, "path": None}
    loop = GLib.MainLoop()

    def on_response(response, results, path=None):
        if holder["path"] and path and str(path) != holder["path"]:
            return
        holder["done"] = True
        holder["response"] = int(response)
        holder["results"] = dict(results)
        if loop.is_running():
            loop.quit()

    receiver = bus.add_signal_receiver(
        on_response,
        signal_name="Response",
        dbus_interface=REQUEST_IFACE,
        bus_name=BUS_NAME,
        path_keyword="path",
    )
    try:
        req = method(*args, options)
        holder["path"] = str(req)
        if not holder["done"]:
            timer = GLib.timeout_add_seconds(timeout, lambda: (loop.quit(), False)[1])
            loop.run()
            try:
                GLib.source_remove(timer)
            except Exception:
                pass
        if not holder["done"]:
            raise TimeoutError("portal request timed out")
        if holder["response"] != 0:
            raise PermissionError(f"portal request rejected: response={holder['response']}")
        return holder["results"]
    finally:
        try:
            receiver.remove()
        except Exception:
            pass


def ensure_session():
    global session_handle
    if session_handle:
        return session_handle
    result = request_call(
        portal.CreateSession,
        (),
        dbus.Dictionary({
            "handle_token": dbus.String(token("create")),
            "session_handle_token": dbus.String(token("session")),
        }, signature="sv"),
        timeout=15,
    )
    handle = result.get("session_handle")
    if not handle:
        raise RuntimeError("portal did not return a session_handle")
    session_handle = dbus.ObjectPath(str(handle))
    request_call(
        portal.SelectDevices,
        (session_handle,),
        dbus.Dictionary({
            "handle_token": dbus.String(token("devices")),
            "types": dbus.UInt32(DEVICE_KEYBOARD | DEVICE_POINTER),
        }, signature="sv"),
        timeout=15,
    )
    try:
        request_call(
            portal.Start,
            (session_handle, dbus.String("")),
            dbus.Dictionary({"handle_token": dbus.String(token("start"))}, signature="sv"),
            timeout=120,
        )
    except Exception:
        session_handle = None
        raise
    return session_handle


def notify(method, *args, finish=False):
    handle = ensure_session()
    options = dbus.Dictionary({"finish": dbus.Boolean(True)} if finish else {}, signature="sv")
    return method(handle, options, *args)


def pointer_to(x, y):
    # RemoteDesktop without a ScreenCast stream exposes relative motion. Clamp
    # to the top-left with an intentionally large negative delta, then move to
    # the requested primary-display coordinate. Compositors clamp at edges.
    notify(portal.NotifyPointerMotion, dbus.Double(-100000.0), dbus.Double(-100000.0))
    notify(portal.NotifyPointerMotion, dbus.Double(float(x)), dbus.Double(float(y)))


def key_event(keysym, state, *, handle=None):
    if handle is None:
        handle = ensure_session()
    portal.NotifyKeyboardKeysym(handle, dbus.Dictionary({}, signature="sv"), dbus.Int32(int(keysym)), dbus.UInt32(state))


def text_keysyms(text):
    # C0 control codepoints are not X11 keysyms. Normalize line endings
    # before emitting any input, and reject unsupported control characters.
    result = []
    for ch in text.replace("\r\n", "\n").replace("\r", "\n"):
        if ch == "\n":
            result.append(KEYSYM["enter"])
        elif ch == "\t":
            result.append(KEYSYM["tab"])
        else:
            cp = ord(ch)
            if cp < 32 or 0x7F <= cp <= 0x9F or 0xD800 <= cp <= 0xDFFF:
                raise ValueError("unsupported control character in text")
            result.append(cp if cp <= 0xFF else (0x01000000 | cp))
    return result


def type_text(text):
    sequence = text_keysyms(text)
    if not sequence:
        return
    handle = ensure_session()
    for ks in sequence:
        try:
            key_event(ks, STATE_PRESSED, handle=handle)
        finally:
            key_event(ks, STATE_RELEASED, handle=handle)


def drag_coordinate(args, name, alias=None):
    value = args.get(name, args.get(alias) if alias else None)
    if isinstance(value, bool) or not isinstance(value, int) or not 0 <= value <= 32768:
        raise ValueError("invalid drag coordinate: " + name)
    return value


def drag_pointer(args):
    x = drag_coordinate(args, "x", "x1")
    y = drag_coordinate(args, "y", "y1")
    x2 = drag_coordinate(args, "x2")
    y2 = drag_coordinate(args, "y2")
    duration = args.get("duration_ms", 350)
    if isinstance(duration, bool) or not isinstance(duration, int) or not 40 <= duration <= 3000:
        raise ValueError("invalid drag duration")
    button = BTN.get(str(args.get("button") or "left").lower())
    if button is None:
        raise ValueError("invalid drag button")
    pointer_to(x, y)
    handle = ensure_session()
    options = dbus.Dictionary({}, signature="sv")
    steps = max(1, min(30, duration // 20))
    try:
        portal.NotifyPointerButton(handle, options, dbus.Int32(button), dbus.UInt32(STATE_PRESSED))
        # Use relative motion while held: never jump to the desktop origin.
        for _ in range(steps):
            portal.NotifyPointerMotion(handle, options, dbus.Double((x2 - x) / steps), dbus.Double((y2 - y) / steps))
            time.sleep(duration / steps / 1000)
    finally:
        # Release only on the already-authorized session, even on failure.
        portal.NotifyPointerButton(handle, options, dbus.Int32(button), dbus.UInt32(STATE_RELEASED))


def handle(args):
    action = str(args.get("action") or "").lower()
    if action not in {"click", "double_click", "move", "scroll", "type", "key", "swipe"}:
        raise ValueError("unsupported input action")
    if action in {"move", "click", "double_click"}:
        pointer_to(int(args.get("x") or 0), int(args.get("y") or 0))
    if action in {"click", "double_click"}:
        button = BTN.get(str(args.get("button") or "left").lower(), BTN["left"])
        count = 2 if action == "double_click" else 1
        for index in range(count):
            notify(portal.NotifyPointerButton, dbus.Int32(button), dbus.UInt32(STATE_PRESSED))
            notify(portal.NotifyPointerButton, dbus.Int32(button), dbus.UInt32(STATE_RELEASED))
            if index + 1 < count:
                time.sleep(0.08)
    elif action == "scroll":
        dx = scroll_delta(args.get("delta_x", 0))
        dy = scroll_delta(args.get("delta_y", 0))
        # XDG smooth-scroll deltas use motion units, not wheel detents.
        if dx or dy:
            notify(portal.NotifyPointerAxis, dbus.Double(dx), dbus.Double(dy))
            notify(portal.NotifyPointerAxis, dbus.Double(0), dbus.Double(0), finish=True)
    elif action == "swipe":
        drag_pointer(args)
    elif action == "type":
        type_text(str(args.get("text") or "")[:65536])
    elif action == "key":
        send_keys(args.get("keys"))
    return {"ok": True, "action": action, "adapter": "xdg-remote-desktop-portal"}


def main():
    global dbus, GLib, bus, portal
    try:
        import dbus
        import dbus.mainloop.glib
        from gi.repository import GLib
        dbus.mainloop.glib.DBusGMainLoop(set_as_default=True)
        bus = dbus.SessionBus()
        portal = dbus.Interface(bus.get_object(BUS_NAME, OBJ_PATH), IFACE)
    except Exception as exc:
        print(json.dumps({"ready": False, "error": f"portal initialization failed: {exc}"}), flush=True)
        return 3
    print(json.dumps({"ready": True, "adapter": "xdg-remote-desktop-portal"}), flush=True)
    revoked = False
    def terminate(_signal, _frame):
        nonlocal revoked
        revoked = True
        raise SystemExit(0)

    signal.signal(signal.SIGTERM, terminate)
    try:
        for line in sys.stdin:
            if revoked:
                break
            req = None
            try:
                req = json.loads(line)
                result = handle(req.get("args") or {})
                print(json.dumps({"id": req.get("id"), "result": result}), flush=True)
            except Exception as exc:
                if revoked:
                    break
                print(json.dumps({"id": req.get("id") if isinstance(req, dict) else None, "error": str(exc)}), flush=True)
    finally:
        if session_handle:
            try:
                dbus.Interface(bus.get_object(BUS_NAME, session_handle), SESSION_IFACE).Close()
            except Exception:
                pass
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
