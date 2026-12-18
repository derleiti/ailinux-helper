from importlib.util import module_from_spec, spec_from_file_location
from pathlib import Path
import unittest

spec = spec_from_file_location("candidate_version_checker",
                               Path(__file__).resolve().parents[1] / "check-android-candidate-version.py")
checker = module_from_spec(spec)
spec.loader.exec_module(checker)


def fixtures(version="2.91.5", codes=(62, 62, 62)):
    return {
        module: f"applicationId '{package}'\nversionName '{version}'\nversionCode {code}\n"
        for (module, (package, _)), code in zip(checker.FLOORS.items(), codes)
    }


class CandidateSourceTest(unittest.TestCase):
    def test_minimum_and_independent_increments(self):
        for codes in ((62, 62, 62), (63, 64, 62)):
            actual = checker.check_editions(fixtures(codes=codes))
            self.assertEqual([x["version_code"] for x in actual.values()], list(codes))

    def test_rejects_stable_and_snapshot_release_names(self):
        for version in ("2.91.3", "2.91.4"):
            with self.subTest(version=version), self.assertRaisesRegex(ValueError, "versionName"):
                checker.check_editions(fixtures(version=version))

    def test_rejects_one_equal_or_older_code(self):
        for codes in ((61, 62, 62), (62, 60, 62), (62, 62, 61)):
            with self.subTest(codes=codes), self.assertRaisesRegex(ValueError, "published floor"):
                checker.check_editions(fixtures(codes=codes))

    def test_rejects_wrong_missing_and_ambiguous_editions(self):
        good = fixtures()
        stale = good["questapp"]
        for invalid in (
            {**good, "questapp": stale.replace("me.ailinux.workspace.quest", "me.ailinux.workspace")},
            {k: v for k, v in good.items() if k != "questapp"},
            {**good, "questapp": stale + "versionCode 63\n"},
        ):
            with self.assertRaisesRegex(ValueError, "questapp"):
                checker.check_editions(invalid)

    def test_desktop_manifest_and_lock_must_match_candidate(self):
        checker.check_desktop({"version": "2.91.5"},
                              {"version": "2.91.5", "packages": {"": {"version": "2.91.5"}}})
        for lock in (
            {"version": "2.91.4", "packages": {"": {"version": "2.91.5"}}},
            {"version": "2.91.5", "packages": {"": {"version": "2.91.4"}}},
            {"version": "2.91.5", "packages": {}},
        ):
            with self.assertRaises(ValueError):
                checker.check_desktop({"version": "2.91.5"}, lock)


if __name__ == "__main__":
    unittest.main()
