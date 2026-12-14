import sys
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import linux_portal_input as bridge


class PortalInputTest(unittest.TestCase):
    def setUp(self):
        session = patch.object(bridge, "ensure_session", return_value="test-session")
        self.session = session.start()
        self.addCleanup(session.stop)

    def test_shortcut_aliases_hold_modifier(self):
        for keys in (["ctrl", "t"], ["Control", "t"], ["Control_L", "t"], ["Ctrl+t"]):
            with patch.object(bridge, 'key_event') as event:
                bridge.handle({'action': 'key', 'keys': keys})
                self.assertEqual([x.args for x in event.call_args_list], [(0xFFE3, 1), (ord('t'), 1), (ord('t'), 0), (0xFFE3, 0)])

    def test_multiple_modifiers_release_in_reverse(self):
        with patch.object(bridge, 'key_event') as event:
            bridge.send_keys(['super', 'shift', 'alt', 'a'])
            self.assertEqual([x.args for x in event.call_args_list], [(0xFFEB, 1), (0xFFE1, 1), (0xFFE9, 1), (97, 1), (97, 0), (0xFFE9, 0), (0xFFE1, 0), (0xFFEB, 0)])

    def test_sequence_and_invalid_key(self):
        with patch.object(bridge, 'key_event') as event:
            with self.assertRaises(ValueError):
                bridge.send_keys(['ctrl', 'unknown key'])
            event.assert_not_called()
            bridge.send_keys(['a', 'b'])
            self.assertEqual([x.args for x in event.call_args_list], [(97, 1), (97, 0), (98, 1), (98, 0)])

    def test_release_on_error(self):
        events = []
        def emit(key, state, **kwargs):
            events.append((key, state))
            if (key, state) == (97, 1): raise RuntimeError('portal error')
        with patch.object(bridge, 'key_event', emit):
            with self.assertRaises(RuntimeError): bridge.send_keys(['ctrl', 'a'])
        self.assertEqual(events, [(0xFFE3, 1), (97, 1), (97, 0), (0xFFE3, 0)])

    def test_denied_consent_never_retries(self):
        self.session.side_effect = PermissionError("denied")
        with patch.object(bridge, "key_event") as event:
            with self.assertRaises(PermissionError): bridge.send_keys(["ctrl", "a"])
            event.assert_not_called()
        self.session.assert_called_once()

    def test_release_error_is_reported_and_other_keys_released(self):
        events = []
        def emit(key, state, **kwargs):
            events.append((key, state))
            if (key, state) == (0xFFE1, 0): raise RuntimeError("release failed")
        with patch.object(bridge, "key_event", emit):
            with self.assertRaisesRegex(RuntimeError, "release failed"):
                bridge.send_keys(["ctrl", "shift", "a"])
        self.assertEqual(events[-2:], [(0xFFE1, 0), (0xFFE3, 0)])
        self.session.assert_called_once()

    def test_wheel_preserves_axes_and_finishes(self):
        portal = SimpleNamespace(NotifyPointerAxis=object())
        with patch.object(bridge, 'portal', portal), patch.object(bridge, 'dbus', SimpleNamespace(Double=float)), patch.object(bridge, 'notify') as notify:
            bridge.handle({'action': 'scroll', 'delta_x': -120, 'delta_y': 480})
            self.assertEqual(notify.call_args_list[0].args, (portal.NotifyPointerAxis, -120., 480.))
            self.assertEqual(notify.call_args_list[1].args, (portal.NotifyPointerAxis, 0., 0.))
            self.assertEqual(notify.call_args_list[1].kwargs, {'finish': True})
            notify.reset_mock(); bridge.handle({'action': 'scroll'}); notify.assert_not_called()
            with self.assertRaises(ValueError): bridge.handle({'action': 'scroll', 'delta_y': float('nan')})
            notify.assert_not_called()

    def test_revocation_stops_buffered_jobs_even_when_cleanup_raises(self):
        import io
        import sys
        from unittest.mock import Mock
        callbacks = {}
        executed = []
        fake_bus = SimpleNamespace(get_object=lambda *_: object())
        fake_dbus = SimpleNamespace(SessionBus=lambda: fake_bus, Interface=lambda *_: SimpleNamespace(Close=lambda: None))
        fake_dbus.mainloop = SimpleNamespace(glib=SimpleNamespace(DBusGMainLoop=lambda **_: None))
        modules = {"dbus": fake_dbus, "dbus.mainloop": fake_dbus.mainloop,
                   "dbus.mainloop.glib": fake_dbus.mainloop.glib,
                   "gi.repository": SimpleNamespace(GLib=object())}
        def handle(args):
            executed.append(args["action"])
            try:
                callbacks["term"](None, None)
            finally:
                raise RuntimeError("release failed")
        with patch.dict(sys.modules, modules), patch.object(bridge.signal, "signal", side_effect=lambda _, cb: callbacks.update(term=cb)), patch.object(bridge, "handle", handle), patch.object(sys, "stdin", io.StringIO('{"id":1,"args":{"action":"drag"}}\n{"id":2,"args":{"action":"click"}}\n')), patch.object(sys, "stdout", io.StringIO()), patch.object(bridge, "session_handle", None):
            self.assertEqual(bridge.main(), 0)
        self.assertEqual(executed, ["drag"])

    def test_exact_stream_geometry_and_scaled_coordinates(self):
        mapping = {"native_size": [2560, 1440], "logical_size": [1280, 720], "position": [-1280, 0]}
        monitor = {"source_type": 1, "position": [-1280, 0], "size": [1280, 720]}
        streams = [(11, monitor), (12, {"source_type": 1, "position": [0, 0], "size": [1280, 720]})]
        self.assertEqual(bridge.mapping_point(mapping, streams, 1280, 720), (11, 640.0, 360.0))
        for bad in ([], [(12, streams[1][1])], [(11, monitor), (13, monitor)]):
            with self.assertRaises(ValueError):
                bridge.mapping_point(mapping, bad, 20, 20)
        with self.assertRaises(ValueError):
            bridge.mapping_point(mapping, [(11, monitor)], 2560, 1440)
        with self.assertRaises(ValueError):
            bridge.mapping_point(mapping, [(11, {**monitor, "source_type": 2})], 20, 20)

    def test_absolute_pointer_rejects_missing_mapping_before_dispatch(self):
        with patch.object(bridge, "requested_mapping", None):
            with self.assertRaises(ValueError):
                bridge.pointer_to(10, 10)
            self.session.assert_not_called()


    def test_absolute_mapping_uses_monitor_origin_and_logical_scale(self):
        mapping = {"native_size": [3840, 2160], "logical_size": [1920, 1080],
                   "position": [-1920, 0]}
        streams = [(7, {"source_type": 1, "position": [-1920, 0], "size": [1920, 1080]}),
                   (8, {"source_type": 1, "position": [0, 0], "size": [1920, 1080]})]
        self.assertEqual(bridge.mapping_point(mapping, streams, 2000, 1000), (7, 1000.0, 500.0))
        for bad in ([], streams[1:], streams + streams[:1],
                    [(7, {"source_type": 2, "position": [-1920, 0], "size": [1920, 1080]})],
                    [(7, {"source_type": 1, "size": [1920, 1080]})]):
            with self.assertRaises(ValueError):
                bridge.mapping_point(mapping, bad, 20, 20)
        for x, y in ((-1, 0), (3840, 0), (0, 2160)):
            with self.assertRaises(ValueError):
                bridge.mapping_point(mapping, streams, x, y)

    def test_pointer_without_mapping_never_opens_portal(self):
        with patch.object(bridge, "requested_mapping", None):
            with self.assertRaisesRegex(ValueError, "selected locally"):
                bridge.pointer_to(1, 1)
        self.session.assert_not_called()

    def test_pointer_uses_absolute_stream_only(self):
        mapping = {"native_size": [2560, 1440], "logical_size": [2560, 1440], "position": [1920, 0]}
        streams = [(42, {"source_type": 1, "position": [1920, 0], "size": [2560, 1440]})]
        from unittest.mock import Mock
        portal = SimpleNamespace(NotifyPointerMotionAbsolute=Mock())
        dbus = SimpleNamespace(Dictionary=lambda *a, **k: {}, UInt32=int, Double=float)
        with patch.object(bridge, "requested_mapping", mapping), patch.object(bridge, "session_streams", streams), patch.object(bridge, "portal", portal), patch.object(bridge, "dbus", dbus):
            bridge.pointer_to(300, 400)
            portal.NotifyPointerMotionAbsolute.assert_called_once_with("test-session", {}, 42, 300.0, 400.0)


class PortalAuthorizationTest(unittest.TestCase):
    def test_incomplete_permission_is_closed_and_cannot_be_reused(self):
        dbus = SimpleNamespace(Dictionary=lambda value, **_: value, String=str, UInt32=int, ObjectPath=str)
        portal = SimpleNamespace(CreateSession=object(), SelectDevices=object(), Start=object())
        with patch.object(bridge, "dbus", dbus), patch.object(bridge, "portal", portal), patch.object(bridge, "requested_mapping", None), patch.object(bridge, "session_handle", None), patch.object(bridge, "session_streams", []), patch.object(bridge, "authorization_failed", False), patch.object(bridge, "close_session") as close, patch.object(bridge, "request_call", side_effect=[{"session_handle": "/session/test"}, {}, {"devices": 1}]) as call:
            with self.assertRaises(PermissionError):
                bridge.ensure_session()
            self.assertIsNone(bridge.session_handle)
            close.assert_called_once_with("/session/test")
            with self.assertRaises(PermissionError):
                bridge.ensure_session()
            self.assertEqual(call.call_count, 3)

    def test_select_devices_failure_does_not_publish_partial_handle(self):
        dbus = SimpleNamespace(Dictionary=lambda value, **_: value, String=str, UInt32=int, ObjectPath=str)
        portal = SimpleNamespace(CreateSession=object(), SelectDevices=object())
        with patch.object(bridge, "dbus", dbus), patch.object(bridge, "portal", portal), patch.object(bridge, "requested_mapping", None), patch.object(bridge, "session_handle", None), patch.object(bridge, "session_streams", []), patch.object(bridge, "authorization_failed", False), patch.object(bridge, "close_session") as close, patch.object(bridge, "request_call", side_effect=[{"session_handle": "/session/test"}, PermissionError("denied")]):
            with self.assertRaises(PermissionError):
                bridge.ensure_session()
            self.assertIsNone(bridge.session_handle)
            close.assert_called_once_with("/session/test")


    def test_keyboard_session_upgrades_once_with_local_screen_grant(self):
        dbus = SimpleNamespace(Dictionary=lambda value, **_: value, String=str, UInt32=int, Boolean=bool, ObjectPath=str)
        portal = SimpleNamespace(CreateSession=object(), SelectDevices=object(), Start=object())
        cast = SimpleNamespace(SelectSources=object())
        dbus.Interface = lambda *a: cast
        bus = SimpleNamespace(get_object=lambda *a: object())
        mapping = {"native_size": [1920,1080], "logical_size": [1920,1080], "position": [0,0]}
        streams = [(42, {"source_type":1, "position":[0,0], "size":[1920,1080]})]
        with patch.object(bridge,"dbus",dbus), patch.object(bridge,"bus",bus), patch.object(bridge,"portal",portal), patch.object(bridge,"requested_mapping",mapping), patch.object(bridge,"session_handle","/old"), patch.object(bridge,"session_requested_screencast",False), patch.object(bridge,"session_streams",[]), patch.object(bridge,"authorization_failed",False), patch.object(bridge,"close_session") as close, patch.object(bridge,"request_call",side_effect=[{"session_handle":"/new"},{},{},{"devices":3,"streams":streams}]) as call:
            self.assertEqual(bridge.ensure_session(),"/new")
            close.assert_called_once_with("/old")
            self.assertEqual(bridge.ensure_session(),"/new")
            self.assertEqual(call.call_count,4)
            self.assertTrue(bridge.session_requested_screencast)
            self.assertEqual(bridge.session_streams,streams)


if __name__ == '__main__': unittest.main()
