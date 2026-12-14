#!/usr/bin/env python3
"""Read only the currently active Linux accessibility window.

No input or action APIs; no fallback to other windows, no editor/password text.
The parent applies the explicit display observation grant before invoking this.
"""
import json
import os
import resource


def unavailable(reason):
    return {"available": False, "adapter": "atspi", "reason": reason,
            "semantic_invoke_supported": False}


def scene(Atspi):
    truncated = False
    def children(node, limit):
        nonlocal truncated
        count = node.get_child_count()
        if count > limit:
            truncated = True
        return [child for index in range(min(count, limit))
                if (child := node.get_child_at_index(index)) is not None]

    def has(node, state):
        return bool(node.get_state_set().contains(state))

    desktop = Atspi.get_desktop(0)
    if desktop is None:
        return unavailable("no accessibility desktop")
    active = []
    for application in children(desktop, 64):
        for window in children(application, 64):
            if has(window, Atspi.StateType.ACTIVE) and has(window, Atspi.StateType.SHOWING):
                active.append(window)
                if len(active) > 1:
                    return unavailable("ambiguous active accessibility window")
    if len(active) != 1:
        return unavailable("no active accessible window")
    window = active[0]
    items = []
    visited = 0

    def walk(node, depth):
        nonlocal visited, truncated
        if depth > 14 or visited >= 500 or len(items) >= 100:
            truncated = True
            return
        visited += 1
        if not has(node, Atspi.StateType.SHOWING):
            return
        role = str(node.get_role_name() or "")
        if "password" in role.lower():
            return
        focused = has(node, Atspi.StateType.FOCUSED)
        editable = has(node, Atspi.StateType.EDITABLE)
        # Accessible labels are useful, but never read the text interface or
        # editable content; editable names/descriptions can also contain values.
        label = "" if editable else str(node.get_name() or "")[:300]
        bounds = None
        try:
            component = node.get_component_iface()
            if component:
                rect = component.get_extents(Atspi.CoordType.SCREEN)
                if rect.width > 0 and rect.height > 0:
                    bounds = [rect.x, rect.y, rect.x + rect.width, rect.y + rect.height]
        except Exception:
            pass
        if label or focused or editable:
            items.append({"role": role, "description": label, "focused": focused,
                          "editable": editable, "bounds": bounds,
                          "enabled": has(node, Atspi.StateType.ENABLED),
                          "clickable": False})
        for child in children(node, 64):
            walk(child, depth + 1)

    walk(window, 0)
    return {"available": True, "adapter": "atspi", "elements": items,
            "count": len(items), "truncated": truncated or visited >= 500 or len(items) >= 100,
            "coordinate_space": "desktop_logical", "semantic_invoke_supported": False}


def main():
    try:
        # libatspi can abort rather than raise if a headless session has no bus.
        resource.setrlimit(resource.RLIMIT_CORE, (0, 0))
        if not os.environ.get("DBUS_SESSION_BUS_ADDRESS"):
            print(json.dumps(unavailable("no desktop session bus")))
            return
        import gi
        gi.require_version("Atspi", "2.0")
        from gi.repository import Atspi
        Atspi.init()
        result = scene(Atspi)
    except Exception:
        result = unavailable("AT-SPI bus or bindings unavailable")
    print(json.dumps(result, ensure_ascii=True))


if __name__ == "__main__":
    main()
