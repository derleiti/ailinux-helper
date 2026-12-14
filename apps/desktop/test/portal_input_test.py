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


if __name__ == '__main__': unittest.main()
