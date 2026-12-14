import importlib.util
from pathlib import Path
import stat
import tempfile
import unittest
import zipfile

spec = importlib.util.spec_from_file_location("unpack", Path(__file__).parents[1] / "unpack-signing-artifact.py")
unpack = importlib.util.module_from_spec(spec)
spec.loader.exec_module(unpack)

APP = unpack.APP
EXEC = "/".join(unpack.EXECUTABLE)
INFO = "/".join(unpack.PLIST)


class ArchiveTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.base = Path(self.temp.name)
        self.path = self.base / "app.zip"
        self.out = self.base / "out"

    def write(self, extra=()):
        with zipfile.ZipFile(self.path, "w") as dst:
            dst.writestr(INFO, b"plist placeholder")
            dst.writestr(EXEC, b"executable placeholder")
            for name, mode in extra:
                member = zipfile.ZipInfo(name)
                member.create_system = 3
                member.external_attr = mode << 16
                dst.writestr(member, b"sample")

    def test_regular_app(self):
        resource = f"{APP}/Contents/Resources/AppIcon.icns"
        self.write([(resource, stat.S_IFREG | 0o644),
                    (f"{APP}/Contents/._Info.plist", stat.S_IFREG | 0o644)])
        unpack.unpack(self.path, self.out)
        self.assertEqual((self.out / EXEC).stat().st_mode & 0o777, 0o755)
        self.assertEqual((self.out / resource).read_bytes(), b"sample")
        self.assertFalse((self.out / APP / "Contents" / "._Info.plist").exists())

    def test_unexpected_paths(self):
        for member in (
            f"{APP}/../outside",
            f"{APP}/Contents/Resources/back\\slash",
            f"{APP}/Contents/Resources/control\nname",
            f"{APP}/Contents/MacOS/extra",
            f"{APP}/Contents/Frameworks/extra",
            "other/Contents/Info.plist",
        ):
            with self.subTest(member=member):
                self.write([(member, stat.S_IFREG | 0o644)])
                with self.assertRaises(ValueError):
                    unpack.unpack(self.path, self.out)
                self.assertFalse(self.out.exists())

    def test_special_files_and_aliases(self):
        for extra in (
            [(f"{APP}/Contents/Resources/symlink", stat.S_IFLNK | 0o777)],
            [(f"{APP}/Contents/Resources/FILE", stat.S_IFREG),
             (f"{APP}/Contents/Resources/file", stat.S_IFREG)],
            [(f"{APP}/Contents/Resources/same/child", stat.S_IFREG),
             (f"{APP}/Contents/Resources/same", stat.S_IFREG)],
        ):
            with self.subTest(extra=extra):
                self.write(extra)
                with self.assertRaises(ValueError):
                    unpack.unpack(self.path, self.out)
                self.assertFalse(self.out.exists())

    def test_outer_artifact_is_one_expected_file(self):
        inner = self.base / "inner.zip"
        with zipfile.ZipFile(self.path, "w") as data:
            data.writestr("Voice-Dictation-macOS-arm64.zip", b"checked bytes")
        unpack.unwrap(self.path, inner)
        self.assertEqual(inner.read_bytes(), b"checked bytes")
        with zipfile.ZipFile(self.path, "a") as data:
            data.writestr("macos/sign-ci.sh", b"unexpected file")
        with self.assertRaises(ValueError):
            unpack.unwrap(self.path, self.out)
        self.assertFalse(self.out.exists())

    def test_missing_executable(self):
        with zipfile.ZipFile(self.path, "w") as dst:
            dst.writestr(INFO, b"plist placeholder")
        with self.assertRaises(ValueError):
            unpack.unpack(self.path, self.out)


if __name__ == "__main__":
    unittest.main()
