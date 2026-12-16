"""Run the same resolver used in LSPosed against differing host layouts."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


class Resolution(unittest.TestCase):
    def test_variants(self):
        java = Path(os.environ["JAVA_HOME"]) / "bin"
        with tempfile.TemporaryDirectory() as work:
            probe = Path(work) / "Probe.java"
            probe.write_text("""
package dev.utkats;
class Probe {
    static class Base { private void grid(int x, String rect) {} }
    static class Legacy extends Base {}
    static class Next { void grid(String rect,int x) {} void tint$2() {} }
    static class Ambiguous { void tint$1() {} void tint$2() {} }
    static class Exact { void tint() {} void tint$2() {} }
    public static void main(String[] args) throws Exception {
        Class<?>[][] signatures={{int.class,String.class},{String.class,int.class}};
        assert Members.variant(Legacy.class,"grid",signatures).getDeclaringClass()==Base.class;
        assert Members.variant(Next.class,"grid",signatures).getParameterTypes()[0]==String.class;
        assert Members.find(Next.class,"tint").getName().equals("tint$2");
        assert Members.find(Next.class,"tint")==Members.find(Next.class,"tint");
        assert Members.find(Exact.class,"tint").getName().equals("tint");
        for (Class<?> type : new Class<?>[]{Legacy.class,Ambiguous.class}) {
            try { Members.find(type,"tint"); throw new AssertionError(); }
            catch (NoSuchMethodException expected) {}
        }
    }
}
""",encoding="utf8")
            ext = ".exe" if os.name == "nt" else ""
            subprocess.run([java / ("javac"+ext), "-d", work,
                "app/src/main/java/dev/utkats/Members.java", probe], check=True)
            subprocess.run([java / ("java"+ext), "-ea", "-cp", work, "dev.utkats.Probe"], check=True)
