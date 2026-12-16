"""Run only isolated decision logic, never the device recovery entry point."""
from pathlib import Path
import os
import subprocess
import tempfile
import unittest

ASSETS = Path("app/src/main/assets")
GUARD = (ASSETS / "guard.sh").read_text()


def shell(script, data=""):
    with tempfile.TemporaryDirectory() as work:
        cmd = ["sh", "-c", script]
        if "TEST_ADB" in os.environ:
            # mktemp creates an isolated shell-owned directory on Android.
            script = 'work=$(mktemp -d /data/local/tmp/gptest.XXXXXX) || exit 1; cd "$work" || exit 1; trap "rm -f count.* last active pending; rmdir $work" EXIT\n' + script
            cmd = [os.environ["TEST_ADB"], "shell", "-T", script]
        return subprocess.run(cmd, input=data, text=True, capture_output=True,
                              cwd=work, check=True).stdout.strip()


class Guard(unittest.TestCase):
    def test_crash_window(self):
        functions = GUARD[GUARD.index("features()"):GUARD.index("# The test branch")]
        loop = GUARD[GUARD.index("while read -r proc;do"):GUARD.index("done) &")+4]
        loop = loop.replace("$(cut -d. -f1 /proc/uptime)", "400")
        for host, key, stamp, result in [
            ("com.android.settings", "a", 399, "a"),
            ("com.android.systemui", "i", 399, "i"),
            ("net.oneplus.launcher", "w", 399, "w"),
            ("com.android.settings", "a", 100, "af"),
            ("com.android.launcher", "p", 399, "dwsf"),
            ("unknown", "a", 399, "")]:
            script = functions + 'rollback(){ echo "$1"; }\n' + f'echo "{stamp} {key}" > last\n' + loop
            for n in (2, 3):
                self.assertEqual(shell(script, (host+"\n")*n), result if n == 3 else "")

    def test_pixel_map_line_endings(self):
        src = (ASSETS / "pixel/control.sh").read_text()
        logic = src[src.index("resolve_map(){"):src.index("bind_ui(){")]
        self.assertNotIn(b"\r", (ASSETS / "pixel/map").read_bytes())
        for ending in (r"\n", r"\r\n"):
            cmd = "touch sample; printf 'Lock sample" + ending + "' > map\n"
            cmd += "resolve_map && cat resolved; rm -f sample map resolved resolved.new map.lf"
            self.assertEqual(shell(logic + cmd), "Lock sample")

    def test_pixel_binder_input(self):
        script = (ASSETS / "pixel/control.sh").read_text()
        for tool in ("settings", "content"):
            self.assertIn(f'/system/bin/{tool} "$@" </dev/null', script)

    def test_boot_reconciliation(self):
        src = (ASSETS / "pixel/control.sh").read_text()
        logic = src[src.index("blocked(){"):src.index("touch operation.lock")]
        logic = logic.replace('exec /system/bin/sh "$D/control.sh"', 'echo')
        for files, mask, result in [
            ("touch active", "", "put global utka_pixel_sounds 1"),
            ("touch active; echo on > pending", "", "put global utka_pixel_sounds 1\non"),
            ("touch active; echo off > pending", "", "off"),
            ("touch active", "a", "off"),
            (":", "", "")]:
            stub = 'settings(){ if [ "$1" = get ]; then echo null; else echo "$@"; fi; }\n'
            args = f'getprop(){{ echo "{mask}"; }}; G=utka_pixel_sounds; set -- recover; {files}\n'
            self.assertEqual(shell(stub + args + logic), result)

    def test_syntax(self):
        for file in ASSETS.rglob("*.sh"):
            shell("sh -n <<'END_SCRIPT'\n"+file.read_text()+"\nEND_SCRIPT")
