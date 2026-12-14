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
SCREENCAST_IFACE = "org.freedesktop.portal.ScreenCast"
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
session_streams = []
session_requested_screencast = False
requested_mapping = None
authorization_failed = False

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
    # XDG Request paths can be derived before calling the method; do not
    # consume a Response signal belonging to another request.
    sender = bus.get_unique_name()[1:].replace(".", "_")
    expected = "/org/freedesktop/portal/desktop/request/" + sender + "/" + str(options["handle_token"])
    holder = {"done": False, "response": 2, "results": {}, "path": expected}
    loop = GLib.MainLoop()

    def on_response(response, results, path=None):
        if not path or str(path) != holder["path"]:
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
        if not holder["done"]:
            try:
                dbus.Interface(bus.get_object(BUS_NAME, holder["path"]), REQUEST_IFACE).Close()
            except Exception:
                pass
        try:
            receiver.remove()
        except Exception:
            pass


def close_session(handle):
    if handle:
        try:
            dbus.Interface(bus.get_object(BUS_NAME, handle), SESSION_IFACE).Close()
        except Exception:
            pass


def ensure_session():
    global session_handle, session_streams, session_requested_screencast, authorization_failed
    if authorization_failed:
        raise PermissionError("portal session was rejected or lost; re-enable computer control locally")
    if session_handle:
        if requested_mapping is None or session_requested_screencast:
            return session_handle
        # A keyboard-only session cannot acquire a ScreenCast stream in place.
        # Upgrade once, with a new explicit OS permission prompt. Never repeat
        # a dispatched mutation or loop on a denied/mismatched stream.
        close_session(session_handle)
        session_handle = None
        session_streams = []
    pending = None
    try:
        result = request_call(
            portal.CreateSession, (),
            dbus.Dictionary({
                "handle_token": dbus.String(token("create")),
                "session_handle_token": dbus.String(token("session")),
            }, signature="sv"), timeout=15)
        handle = result.get("session_handle")
        if not handle:
            raise RuntimeError("portal did not return a session_handle")
        pending = dbus.ObjectPath(str(handle))
        request_call(
            portal.SelectDevices, (pending,),
            dbus.Dictionary({"handle_token": dbus.String(token("devices")),
                             "types": dbus.UInt32(DEVICE_KEYBOARD | DEVICE_POINTER)}, signature="sv"),
            timeout=15)
        if requested_mapping is not None:
            # An authorized RemoteDesktop session can also select a monitor
            # stream; the portal presents the combined permission to the user.
            cast = dbus.Interface(bus.get_object(BUS_NAME, OBJ_PATH), SCREENCAST_IFACE)
            request_call(cast.SelectSources, (pending,),
                         dbus.Dictionary({"handle_token": dbus.String(token("sources")),
                                          "types": dbus.UInt32(1),
                                          "multiple": dbus.Boolean(False)}, signature="sv"), timeout=15)
        started = request_call(
            portal.Start, (pending, dbus.String("")),
            dbus.Dictionary({"handle_token": dbus.String(token("start"))}, signature="sv"),
            timeout=120)
        devices = int(started.get("devices", 0))
        if devices & (DEVICE_KEYBOARD | DEVICE_POINTER) != (DEVICE_KEYBOARD | DEVICE_POINTER):
            raise PermissionError("portal did not grant both keyboard and pointer")
        # Publish only a fully authorized session. A denied SelectDevices or
        # Start must not leave a half-created global handle.
        session_streams = list(started.get("streams", []))
        session_requested_screencast = requested_mapping is not None
        session_handle = pending
        return session_handle
    except BaseException:
        close_session(pending)
        session_handle = None
        session_streams = []
        session_requested_screencast = False
        authorization_failed = True
        raise


def mapping_point(mapping, streams, x, y):
    """Match the separately locally selected capture to a portal monitor.
    Only exact unique compositor geometry is accepted, never origin guesses."""
    if not isinstance(mapping, dict):
        raise ValueError("absolute input needs an unambiguous locally selected monitor")
    try:
        native = tuple(mapping["native_size"])
        position = tuple(mapping["position"])
        logical = tuple(mapping["logical_size"])
        if len(native) != 2 or len(position) != 2 or len(logical) != 2:
            raise ValueError("invalid monitor mapping")
        if any(isinstance(v, bool) or not isinstance(v, int) for v in native + position + logical):
            raise ValueError("invalid monitor mapping")
        if any(v <= 0 for v in native + logical) or not (0 <= x < native[0] and 0 <= y < native[1]):
            raise ValueError("coordinate outside captured monitor")
        matches = []
        for stream, properties in streams:
            if int(properties.get("source_type", 0)) != 1:
                continue
            if tuple(properties.get("position", ())) != position:
                continue
            size = tuple(properties.get("logical_size", properties.get("size", ())))
            if size == logical:
                matches.append(int(stream))
        if len(matches) != 1:
            raise ValueError("portal stream does not uniquely match the captured monitor; select display again locally")
        return matches[0], float(x) * logical[0] / native[0], float(y) * logical[1] / native[1]
    except (KeyError, TypeError, OverflowError) as error:
        raise ValueError("invalid monitor mapping") from error


def notify(method, *args, finish=False):
    handle = ensure_session()
    options = dbus.Dictionary({"finish": dbus.Boolean(True)} if finish else {}, signature="sv")
    return method(handle, options, *args)


def pointer_to(x, y):
    # Validate geometry before opening a portal permission prompt.
    if requested_mapping is None:
        raise ValueError("absolute input unavailable until a monitor is selected locally")
    handle = ensure_session()
    stream, logical_x, logical_y = mapping_point(requested_mapping, session_streams, x, y)
    portal.NotifyPointerMotionAbsolute(handle, dbus.Dictionary({}, signature="sv"),
                                       dbus.UInt32(stream), dbus.Double(logical_x), dbus.Double(logical_y))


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
    # Validate both endpoints before pressing any button.
    if requested_mapping is None:
        raise ValueError("drag requires a locally selected monitor")
    native = requested_mapping.get("native_size", ())
    if len(native) != 2 or not (0 <= x < native[0] and 0 <= y < native[1] and 0 <= x2 < native[0] and 0 <= y2 < native[1]):
        raise ValueError("drag coordinate outside captured monitor")
    pointer_to(x, y)
    handle = ensure_session()
    options = dbus.Dictionary({}, signature="sv")
    steps = max(1, min(30, duration // 20))
    try:
        portal.NotifyPointerButton(handle, options, dbus.Int32(button), dbus.UInt32(STATE_PRESSED))
        # Use the same stream-local absolute mapping throughout the drag.
        for index in range(1, steps + 1):
            pointer_to(x + (x2 - x) * index / steps, y + (y2 - y) * index / steps)
            time.sleep(duration / steps / 1000)
    finally:
        # Release only on the already-authorized session, even on failure.
        portal.NotifyPointerButton(handle, options, dbus.Int32(button), dbus.UInt32(STATE_RELEASED))


def handle(args):
    global requested_mapping
    # This descriptor is supplied by the trusted Electron broker, not by MCP.
    requested_mapping = args.get("_portal_mapping")
    action = str(args.get("action") or "").lower()
    if action not in {"click", "double_click", "move", "scroll", "type", "key", "swipe"}:
        raise ValueError("unsupported input action")
    if action in {"move", "click", "double_click"}:
        pointer_to(drag_coordinate(args, "x"), drag_coordinate(args, "y"))
    if action in {"click", "double_click"}:
        button = BTN.get(str(args.get("button") or "left").lower())
        if button is None:
            raise ValueError("invalid mouse button")
        count = 2 if action == "double_click" else 1
        for index in range(count):
            handle = ensure_session()
            options = dbus.Dictionary({}, signature="sv")
            try:
                portal.NotifyPointerButton(handle, options, dbus.Int32(button), dbus.UInt32(STATE_PRESSED))
            finally:
                portal.NotifyPointerButton(handle, options, dbus.Int32(button), dbus.UInt32(STATE_RELEASED))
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
    return {"ok": True, "action": action, "adapter": "xdg-remote-desktop-portal",
            "input_dispatched": True, "outcome_verified": False}


def main():
    global dbus, GLib, bus, portal, session_handle, session_streams, authorization_failed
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
                if not isinstance(exc, ValueError):
                    close_session(session_handle)
                    session_handle = None
                    session_streams = []
                    authorization_failed = True
                print(json.dumps({"id": req.get("id") if isinstance(req, dict) else None, "error": str(exc)}), flush=True)
    finally:
        close_session(session_handle)
        session_handle = None
        session_streams = []
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
