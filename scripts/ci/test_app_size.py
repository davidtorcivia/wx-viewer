import contextlib
import importlib.util
import io
import os
import tempfile
import unittest
import zipfile
from pathlib import Path

SPEC = importlib.util.spec_from_file_location("check_app_size", Path(__file__).with_name("check-app-size.py"))
size = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(size)


class AppSizeTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)

    def app(self, library, packed=False, types=("arm64-v8a",)):
        path = self.folder / "app.apk"
        with zipfile.ZipFile(path, "w") as out:
            for kind in types:
                out.writestr(f"lib/{kind}/libmap.so", library,
                             zipfile.ZIP_DEFLATED if packed else zipfile.ZIP_STORED)
            out.writestr("classes.dex", b"dex" * 100, zipfile.ZIP_DEFLATED if packed else zipfile.ZIP_STORED)
            out.writestr("assets/land.json", b"{}")
        return path

    def gate(self, path):
        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            return size.main([str(path)])

    def test_unpacked_libraries_and_code_count_once_on_the_phone_and_packed_in_the_download(self):
        path = self.app(bytes(9_000_000))
        app = size.measure(path)
        self.assertEqual(app["installed"], path.stat().st_size)
        self.assertLess(app["download"], 100_000)
        self.assertEqual(sum(app["parts"].values()), path.stat().st_size)
        self.assertEqual(self.gate(path), 0)

    def test_packed_libraries_and_code_count_twice_on_the_phone(self):
        path = self.app(bytes(15_900_000), packed=True)
        self.assertEqual(size.measure(path)["installed"], path.stat().st_size + 15_900_000 + 300)
        self.assertEqual(self.gate(path), 0)
        self.assertEqual(self.gate(self.app(bytes(16_000_000), packed=True)), 1)

    def test_download_over_the_limit_fails(self):
        self.assertEqual(self.gate(self.app(os.urandom(7_900_000))), 0)
        self.assertEqual(self.gate(self.app(os.urandom(8_000_001))), 1)

    def test_installed_over_the_limit_fails(self):
        self.assertEqual(self.gate(self.app(bytes(16_000_000))), 1)

    def test_more_or_less_than_one_processor_type_fails(self):
        self.assertEqual(self.gate(self.app(b"so", types=("arm64-v8a", "x86_64"))), 1)
        self.assertEqual(self.gate(self.app(b"so", types=())), 1)


if __name__ == "__main__":
    unittest.main()
