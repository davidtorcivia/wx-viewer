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

    def app(self, library, packed=False, types=("arm64-v8a",), cities=(), quicks=(), looks=(), settings=(), dresses=(), code=300):
        path = self.folder / "app.apk"
        with zipfile.ZipFile(path, "w") as out:
            for kind in types:
                out.writestr(f"lib/{kind}/libmap.so", library,
                             zipfile.ZIP_DEFLATED if packed else zipfile.ZIP_STORED)
            out.writestr("classes.dex", b"dex" * (code // 3), zipfile.ZIP_DEFLATED if packed else zipfile.ZIP_STORED)
            out.writestr("assets/land.json", b"{}")
            for name, weight in cities:
                out.writestr(f"assets/cities/{name}.pack", os.urandom(weight), zipfile.ZIP_STORED)
            for name, weight in looks:
                out.writestr(f"assets/cities/{name}.looks", os.urandom(weight), zipfile.ZIP_STORED)
            for name, weight in quicks:
                out.writestr(f"assets/cities/{name}.quick", os.urandom(weight), zipfile.ZIP_STORED)
            for name, weight in settings:
                out.writestr(f"assets/sheets/{name}.sheets", os.urandom(weight), zipfile.ZIP_STORED)
            for name, weight in dresses:
                out.writestr(f"assets/dresses/{name}.dress", os.urandom(weight), zipfile.ZIP_STORED)
        return path

    @staticmethod
    def too_many(weight, limit):
        """So many of this weight go just over the limit, whatever it is."""
        return limit // weight + 1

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
        path = self.app(bytes(19_900_000), packed=True)
        self.assertEqual(size.measure(path)["installed"], path.stat().st_size + 19_900_000 + 300)
        self.assertEqual(self.gate(path), 0)
        self.assertEqual(self.gate(self.app(bytes(20_000_000), packed=True)), 1)

    def test_android_8_writes_the_code_out_and_is_named_but_does_not_fail(self):
        path = self.app(bytes(19_800_000), code=90_000)
        app = size.measure(path)
        self.assertEqual(app["installed"], path.stat().st_size)
        self.assertEqual(app["installed_8"], path.stat().st_size + 90_000)
        self.assertEqual(size.warnings(app), [])
        path = self.app(bytes(19_800_000), code=120_000)
        self.assertIn("Android 8", " ".join(size.warnings(size.measure(path))))
        self.assertIn("installed without cities and settings on Android 8", size.table([size.measure(path)]))
        self.assertEqual(self.gate(path), 0)
        packed = size.measure(self.app(bytes(1000), packed=True))
        self.assertEqual(packed["installed_8"], packed["installed"])

    def test_open_cities_are_counted_for_themselves_and_have_their_limits(self):
        app = size.measure(self.app(bytes(1000), quicks=[("a", 2_400_000)]))
        self.assertLess(app["installed"], 10_000)
        self.assertEqual({"a": 2_400_000}, app["quicks"])
        self.assertIn("cities laid open", size.table([app]))
        self.assertEqual([], size.faults(app))
        self.assertIn("the open city a", " ".join(size.faults({**app, "quicks": {"a": 2_500_001}})))
        self.assertIn("all open cities", " ".join(size.faults({**app, "quicks": {str(i): 2_400_000 for i in range(self.too_many(2_400_000, size.QUICKS_LIMIT))}})))

    def test_first_pictures_are_counted_for_themselves_and_have_their_limits(self):
        app = size.measure(self.app(bytes(1000), looks=[("a", 2_900_000)]))
        self.assertLess(app["installed"], 10_000)
        self.assertEqual({"a": 2_900_000}, app["looks"])
        self.assertIn("first pictures of the cities", size.table([app]))
        self.assertEqual([], size.faults(app))
        self.assertIn("the first pictures of a", " ".join(size.faults({**app, "looks": {"a": 3_000_001}})))
        self.assertIn("all first pictures", " ".join(size.faults({**app, "looks": {str(i): 2_900_000 for i in range(self.too_many(2_900_000, size.LOOKS_LIMIT))}})))

    def test_download_over_the_limit_fails(self):
        self.assertEqual(self.gate(self.app(os.urandom(7_900_000))), 0)
        self.assertEqual(self.gate(self.app(os.urandom(8_000_001))), 1)

    def test_installed_over_the_limit_fails(self):
        self.assertEqual(self.gate(self.app(bytes(20_000_000))), 1)

    def test_more_or_less_than_one_processor_type_fails(self):
        self.assertEqual(self.gate(self.app(b"so", types=("arm64-v8a", "x86_64"))), 1)
        self.assertEqual(self.gate(self.app(b"so", types=())), 1)

    def test_cities_have_limits_of_their_own_and_do_not_count_as_app(self):
        # As many as there may be.
        full = [(f"city{i}", size.CITY_LIMIT) for i in range(size.CITIES_LIMIT // size.CITY_LIMIT)]
        path = self.app(os.urandom(7_900_000), cities=full)
        app = size.measure(path)
        self.assertEqual(app["installed"], path.stat().st_size - size.CITIES_LIMIT)
        self.assertAlmostEqual(app["download"], 7_900_000, delta=20_000)
        self.assertEqual(app["parts"]["cities"], size.CITIES_LIMIT)
        self.assertEqual(self.gate(path), 0)

    def test_one_city_over_its_limit_fails(self):
        path = self.app(b"so", cities=[("small", 10), ("great", 1_000_001)])
        self.assertEqual(self.gate(path), 1)
        self.assertIn("great", " ".join(size.faults(size.measure(path))))

    def test_all_cities_over_their_limit_fail_and_the_heaviest_is_named(self):
        path = self.app(b"so", cities=[(f"city{i}", 900_000) for i in range(self.too_many(900_000, size.CITIES_LIMIT) - 1)] + [("heavy", 950_000)])
        self.assertEqual(self.gate(path), 1)
        self.assertIn("heavy (950,000 bytes) is the heaviest", " ".join(size.faults(size.measure(path))))

    def test_settings_have_limits_of_their_own_and_do_not_count_as_app_or_cities(self):
        path = self.app(os.urandom(7_900_000), cities=[("one", 1_000_000)], settings=[(f"land{i}", size.SETTING_LIMIT) for i in range(size.SETTINGS_LIMIT // size.SETTING_LIMIT)])
        app = size.measure(path)
        self.assertEqual(app["installed"], path.stat().st_size - 1_000_000 - size.SETTINGS_LIMIT)
        self.assertAlmostEqual(app["download"], 7_900_000, delta=30_000)
        self.assertEqual(app["parts"]["settings"], size.SETTINGS_LIMIT)
        self.assertEqual(self.gate(path), 0)
        path = self.app(b"so", settings=[("small", 10), ("great", 4_000_001)])
        self.assertEqual(self.gate(path), 1)
        self.assertIn("the setting great", " ".join(size.faults(size.measure(path))))
        path = self.app(b"so", settings=[(f"land{i}", 3_600_000) for i in range(self.too_many(3_600_000, size.SETTINGS_LIMIT) - 1)] + [("heavy", 3_900_000)])
        self.assertEqual(self.gate(path), 1)
        self.assertIn("heavy (3,900,000 bytes) is the heaviest", " ".join(size.faults(size.measure(path))))

    def test_dresses_have_limits_of_their_own_and_do_not_count_as_app(self):
        full = [(f"ny-day{i}", size.DRESS_LIMIT) for i in range(size.DRESSES_LIMIT // size.DRESS_LIMIT)]
        path = self.app(os.urandom(7_900_000), dresses=full)
        app = size.measure(path)
        weight = len(full) * size.DRESS_LIMIT
        self.assertEqual((weight, path.stat().st_size - weight), (app["parts"]["dresses"], app["installed"]))
        self.assertAlmostEqual(app["download"], 7_900_000, delta=40_000)
        self.assertEqual(self.gate(path), 0)
        self.assertEqual(self.gate(self.app(b"so", dresses=full + [("ny-last", size.DRESS_LIMIT)])), 1)
        path = self.app(b"so", dresses=[("ny-halloween", 30_000), ("plains-fourth", 120_001)])
        self.assertEqual(self.gate(path), 1)
        self.assertIn("the dress plains-fourth", " ".join(size.faults(size.measure(path))))


if __name__ == "__main__":
    unittest.main()
