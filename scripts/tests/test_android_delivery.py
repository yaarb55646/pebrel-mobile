"""Behavior tests for offline Android delivery evidence, using synthetic artifacts."""
from pathlib import Path
import hashlib
import json
import os
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

from scripts import check_android_delivery as delivery


CHECKER = Path(__file__).resolve().parents[1] / "check_android_delivery.py"


class AndroidDeliveryTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.write("mobile/app.kt", "original source")
        self.write("app.apk", "synthetic APK; not a signature or native audit")
        self.write("run.log", "> Task :app:testDebugUnitTest\n> Task :app:lintPreview\n"
                   "> Task :app:assemblePreview UP-TO-DATE\nBUILD SUCCESSFUL in 1m\n")
        self.xml = ('<testsuite name="Recovery" tests="2" failures="0" errors="0" skipped="1" '
                    'timestamp="2026-12-03T02:00:01"><testcase classname="Recovery" name="home"/>'
                    '<testcase classname="Recovery" name="tmux"><skipped message="tmux absent"/>'
                    '</testcase></testsuite>')
        self.write("results/TEST-Recovery.xml", self.xml)
        self.write("lint.xml", '<issues><issue id="Existing" severity="Warning"/></issues>')
        self.scope = {"expected_suites": ["Recovery"],
                      "expected_cases": ["Recovery#home", "Recovery#tmux"]}
        self.write("test-scope.json", json.dumps(self.scope))
        self.write("source.json", json.dumps({"schema": 1, "created_at": "2026-12-03T02:00:00+00:00",
                   "test_scope": self.scope, "source_roots": ["mobile"],
                   "files": {"mobile/app.kt": self.hash("mobile/app.kt")}}))
        self.receipt = {
            "schema": 1, "started_at": "2026-12-03T02:00:00+00:00",
            "finished_at": "2026-12-03T02:01:00+00:00",
            "source": self.ref("source.json"), "source_roots": ["mobile"],
            "run": {"exit_code": 0, "log": self.ref("run.log"),
                    "tasks": [":app:testDebugUnitTest", ":app:lintPreview", ":app:assemblePreview"]},
            "junit": [self.ref("results/TEST-Recovery.xml")],
            "expected_suites": ["Recovery"],
            "expected_cases": ["Recovery#home", "Recovery#tmux"],
            "allowed_skips": {"Recovery#tmux": "Windows host lacks tmux"},
            "lint": self.ref("lint.xml"), "apk": self.ref("app.apk"),
            "device": {"status": "not_run", "reason": "No attached phone"},
        }

    def write(self, name, text):
        p = self.root / name
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(text, encoding="utf-8")

    def hash(self, name):
        return hashlib.sha256((self.root / name).read_bytes()).hexdigest()

    def ref(self, name):
        return {"path": name, "sha256": self.hash(name)}

    def invoke(self, env=None):
        self.write("receipt.json", json.dumps(self.receipt, ensure_ascii=False))
        return subprocess.run([sys.executable, str(CHECKER), "check", "--root", str(self.root),
                               "--receipt", str(self.root / "receipt.json")],
                              capture_output=True, encoding="utf-8", env=env)

    def reject(self, phrase):
        result = self.invoke()
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertIn(phrase, result.stderr)

    def test_valid_existing_skip_and_up_to_date_build_are_not_false_positives(self):
        result = self.invoke()
        self.assertEqual(result.returncode, 0, result.stderr)
        report = json.loads(result.stdout)
        self.assertEqual(report["tests"], {"total": 2, "passed": 1, "skipped": 1, "suites": 1})
        self.assertEqual(report["device"]["status"], "not_run")
        self.assertEqual(report["lint_warnings"], 1)
        self.assertFalse(report["proves_apk_signature_or_device_behavior"])

    def test_stale_or_failed_log_cannot_be_hidden_by_success_line(self):
        self.write("run.log", "BUILD SUCCESSFUL\nBUILD FAILED\n")
        self.receipt["run"]["log"] = self.ref("run.log")
        self.reject("failed")

    def test_nonzero_exit_rejected(self):
        self.receipt["run"]["exit_code"] = 1
        self.reject("exit")

    def test_missing_task_rejected(self):
        self.write("run.log", "> Task :app:assemblePreview\nBUILD SUCCESSFUL\n")
        self.receipt["run"]["log"] = self.ref("run.log")
        self.reject("task")

    def test_failed_testcase_even_if_counts_claim_pass(self):
        self.write("results/TEST-Recovery.xml", self.xml.replace('name="home"/>',
                   'name="home"><failure message="broken"/></testcase>'))
        self.receipt["junit"] = [self.ref("results/TEST-Recovery.xml")]
        self.reject("test")

    def test_stale_junit_timestamp(self):
        self.write("results/TEST-Recovery.xml", self.xml.replace("02:00:01", "01:00:01"))
        self.receipt["junit"] = [self.ref("results/TEST-Recovery.xml")]
        self.reject("stale")

    def test_gradle_second_precision_timestamp_in_start_second_is_valid(self):
        self.receipt["started_at"] = "2026-12-03T02:00:01.500000+00:00"
        result = self.invoke()
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_explicit_fractional_timestamp_cannot_precede_run(self):
        self.receipt["started_at"] = "2026-12-03T02:00:01.500000+00:00"
        for fraction in (".100000", ".000000"):
            with self.subTest(fraction=fraction):
                self.write("results/TEST-Recovery.xml", self.xml.replace("02:00:01", "02:00:01" + fraction))
                self.receipt["junit"] = [self.ref("results/TEST-Recovery.xml")]
                self.reject("stale")

    def test_missing_suite(self):
        self.receipt["expected_suites"].append("Missing")
        self.reject("scope")

    def test_empty_or_malformed_junit(self):
        self.receipt["junit"] = []
        self.reject("JUnit")
        self.write("bad.xml", "not XML")
        self.receipt["junit"] = [self.ref("bad.xml")]
        self.reject("XML")

    def test_unknown_skip_rejected(self):
        self.receipt["allowed_skips"] = {}
        self.reject("skip")

    def test_source_changed_or_added_after_snapshot(self):
        self.write("mobile/app.kt", "changed source")
        self.reject("source")
        self.write("mobile/app.kt", "original source")
        self.write("mobile/new.kt", "new unverified behavior")
        self.reject("source")

    def test_source_scope_cannot_narrow_to_hide_new_files(self):
        self.write("mobile/new.kt", "new source outside reduced receipt scope")
        self.receipt["source_roots"] = ["mobile/app.kt"]
        self.reject("source roots")

    def test_apk_and_receipt_hash_mismatch(self):
        self.write("app.apk", "different APK")
        self.reject("hash")

    def test_lint_error_rejected_warning_allowed(self):
        self.write("lint.xml", '<issues><issue id="Bad" severity="Error"/></issues>')
        self.receipt["lint"] = self.ref("lint.xml")
        self.reject("lint")

    def test_relative_escape_not_read(self):
        self.receipt["apk"]["path"] = "../elsewhere.apk"
        self.reject("outside")

    def test_no_device_claim_without_evidence(self):
        self.receipt["device"] = {"status": "passed"}
        self.reject("device")

    def test_repeated_xml_cannot_inflate_suite(self):
        self.receipt["junit"].append(self.receipt["junit"][0])
        self.reject("duplicate")

    def test_snapshot_cannot_replace_prior_evidence(self):
        result = subprocess.run([sys.executable, str(CHECKER), "snapshot", "--root", str(self.root),
                                 "--test-scope", str(self.root / "test-scope.json"),
                                 "--source-root", "mobile", "--output", str(self.root / "source.json")],
                                capture_output=True, encoding="utf-8")
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(json.loads((self.root / "source.json").read_text())["created_at"],
                         "2026-12-03T02:00:00+00:00")

    def test_removed_source_or_missing_evidence_file_rejected(self):
        (self.root / "mobile/app.kt").unlink()
        self.reject("source")
        self.write("mobile/app.kt", "original source")
        (self.root / "run.log").unlink()
        self.reject("missing evidence")

    def test_snapshot_created_after_test_run_rejected(self):
        snapshot = json.loads((self.root / "source.json").read_text())
        snapshot["created_at"] = "2026-12-03T02:00:30+00:00"
        self.write("source.json", json.dumps(snapshot))
        self.receipt["source"] = self.ref("source.json")
        self.reject("precede")

    def test_recorded_device_file_is_not_interpreted_as_device_pass(self):
        self.write("device.txt", "Measured observation; OEM freezing reproduced")
        self.receipt["device"] = {"status": "recorded", "evidence": [self.ref("device.txt")]}
        result = self.invoke()
        self.assertEqual(result.returncode, 0, result.stderr)
        report = json.loads(result.stdout)
        self.assertEqual(report["device"]["status"], "recorded")
        self.assertFalse(report["proves_apk_signature_or_device_behavior"])

    def test_snapshot_records_real_files_and_detects_ignored_outputs(self):
        self.write("mobile/build.gradle.kts", "build config")
        self.write("mobile/app/build/generated.kt", "generated output")
        result = subprocess.run([sys.executable, str(CHECKER), "snapshot", "--root", str(self.root),
                                 "--test-scope", str(self.root / "test-scope.json"),
                                 "--source-root", "mobile", "--output", str(self.root / "new-source.json")],
                                capture_output=True, encoding="utf-8")
        self.assertEqual(result.returncode, 0, result.stderr)
        record = json.loads((self.root / "new-source.json").read_text())
        self.assertEqual(set(record["files"]), {"mobile/app.kt", "mobile/build.gradle.kts"})
        self.assertEqual(record["test_scope"], self.scope)
        self.assertEqual(record["source_roots"], ["mobile"])

    def test_nested_skip_cannot_be_counted_as_pass(self):
        self.write("results/TEST-Recovery.xml", self.xml.replace('skipped="1"', 'skipped="0"')
                   .replace('<skipped message="tmux absent"/>', '<unexpected><skipped/></unexpected>'))
        self.receipt["junit"] = [self.ref("results/TEST-Recovery.xml")]
        self.receipt["allowed_skips"] = {}
        self.reject("skip")

    def test_success_before_tasks_does_not_complete_run(self):
        log = (self.root / "run.log").read_text().replace("BUILD SUCCESSFUL in 1m\n", "")
        self.write("run.log", "BUILD SUCCESSFUL in 1m\n" + log)
        self.receipt["run"]["log"] = self.ref("run.log")
        self.reject("success")

    def test_duplicate_task_with_no_source_is_not_evidence(self):
        log = (self.root / "run.log").read_text().replace(
            "BUILD SUCCESSFUL", "> Task :app:testDebugUnitTest NO-SOURCE\nBUILD SUCCESSFUL")
        self.write("run.log", log)
        self.receipt["run"]["log"] = self.ref("run.log")
        self.reject("task")

    def test_cached_test_is_not_a_fresh_run(self):
        original = (self.root / "run.log").read_text()
        for state in ("FROM-CACHE", "UP-TO-DATE", "SKIPPED", "NO-SOURCE"):
            with self.subTest(state=state):
                self.write("run.log", original.replace(":app:testDebugUnitTest\n",
                           ":app:testDebugUnitTest " + state + "\n"))
                self.receipt["run"]["log"] = self.ref("run.log")
                self.reject("test task")

    def test_missing_case_even_when_counts_and_skips_are_adjusted(self):
        self.write("results/TEST-Recovery.xml", self.xml.replace('tests="2"', 'tests="1"')
                   .replace('skipped="1"', 'skipped="0"')
                   .replace('<testcase classname="Recovery" name="tmux"><skipped message="tmux absent"/>'
                            '</testcase>', ''))
        self.receipt["junit"] = [self.ref("results/TEST-Recovery.xml")]
        self.receipt["allowed_skips"] = {}
        self.reject("case set")

    def test_suite_label_cannot_cover_unrelated_class(self):
        self.write("results/TEST-Recovery.xml", self.xml.replace('classname="Recovery"', 'classname="Unrelated"', 1))
        self.receipt["junit"] = [self.ref("results/TEST-Recovery.xml")]
        self.reject("classname")

    def test_test_scope_cannot_be_reduced_after_snapshot(self):
        self.receipt["expected_cases"].remove("Recovery#tmux")
        self.reject("scope")

    def test_missing_test_scope_in_snapshot_is_rejected(self):
        snapshot = json.loads((self.root / "source.json").read_text())
        del snapshot["test_scope"]
        self.write("source.json", json.dumps(snapshot))
        self.receipt["source"] = self.ref("source.json")
        self.reject("scope")

    def test_nested_lint_error_cannot_be_ignored(self):
        self.write("lint.xml", '<issues><unexpected><issue severity="Error"/></unexpected></issues>')
        self.receipt["lint"] = self.ref("lint.xml")
        self.reject("lint")

    def test_utf8_output_even_when_windows_console_is_cp1252(self):
        self.receipt["device"]["reason"] = "当前未连接测试手机"
        result = self.invoke({**os.environ, "PYTHONIOENCODING": "cp1252"})
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(json.loads(result.stdout)["device"]["reason"], "当前未连接测试手机")
        self.receipt["apk"]["path"] = "不存在.apk"
        result = self.invoke({**os.environ, "PYTHONIOENCODING": "cp1252"})
        self.assertEqual(result.returncode, 1)
        self.assertIn("不存在.apk", result.stderr)
        self.assertNotIn("Traceback", result.stderr)

    def test_unreadable_source_directory_cannot_be_silently_excluded(self):
        self.write("mobile/unreadable/test.kt", "required source")
        original = os.scandir

        def scanned(path):
            if Path(path).name == "unreadable":
                raise PermissionError("source directory unreadable")
            return original(path)

        with mock.patch.object(delivery.os, "scandir", side_effect=scanned):
            with self.assertRaisesRegex(PermissionError, "unreadable"):
                delivery.sources(self.root, ["mobile"])

    def test_redirected_source_directory_is_rejected(self):
        outside = tempfile.TemporaryDirectory()
        self.addCleanup(outside.cleanup)
        (Path(outside.name) / "outside.kt").write_text("outside source", encoding="utf-8")
        link = self.root / "mobile/redirected"
        if os.name == "nt":
            result = subprocess.run(["cmd", "/c", "mklink", "/J", str(link), outside.name],
                                    capture_output=True)
            self.assertEqual(result.returncode, 0, repr(result.stderr))
            self.addCleanup(link.rmdir)
        else:
            link.symlink_to(outside.name, target_is_directory=True)
            self.addCleanup(link.unlink)
        for roots in (["mobile"], ["mobile/redirected"]):
            with self.subTest(roots=roots):
                with self.assertRaises(ValueError):
                    delivery.sources(self.root, roots)


if __name__ == "__main__":
    unittest.main()
