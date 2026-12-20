"""Offline consistency check for declared Android test/build evidence; not device attestation.

Capture source before running checks. Archive raw results and their SHA256 in a
receipt afterwards. All receipt paths are relative to --root. This tool never
runs a receipt command, installs an APK, changes a phone, or contacts a service.
"""
from pathlib import Path
import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
import re
import stat
import sys
import xml.etree.ElementTree as ET


# Generated directories are excluded explicitly; actual native artifacts still
# require verify_ghostty_apk.py and apksigner, outside this evidence checker.
GENERATED = {"build", ".gradle", ".git", "node_modules", "__pycache__"}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def inside(root, name):
    require(isinstance(name, str) and name.strip(), "missing path")
    require(not Path(name).is_absolute() and not Path(name).drive and ".." not in Path(name).parts,
            "path outside evidence root: relative paths required")
    path = (root / name).resolve()
    require(path.is_relative_to(root), "path outside evidence root")
    return path


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def read_xml(path):
    try:
        return ET.parse(path).getroot()
    except ET.ParseError as error:
        raise ValueError("invalid XML: " + str(path)) from error


def stamp(value, junit=False):
    require(isinstance(value, str), "missing timestamp")
    parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    if junit and parsed.tzinfo is None:
        parsed = parsed.replace(tzinfo=timezone.utc)  # Gradle JUnit XML uses UTC.
    require(parsed.tzinfo is not None, "timestamp must include timezone")
    return parsed


def source_path(root, path):
    require(path.resolve(strict=True).is_relative_to(root), "source path outside evidence root")
    current = path
    while current != root:
        info = current.lstat()
        require(not stat.S_ISLNK(info.st_mode) and not (
            getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT),
            "redirected source path (symlink/reparse point): " + str(current))
        current = current.parent
    return path


def walk_error(error):
    raise error


def sources(root, roots):
    require(isinstance(roots, list) and roots and all(isinstance(p, str) for p in roots),
            "source_roots must be a nonempty list")
    result = {}
    for name in roots:
        inside(root, name)
        target = source_path(root, root / name)
        candidates = [target] if target.is_file() else []
        if target.is_dir():
            for directory, children, files in os.walk(target, followlinks=False, onerror=walk_error):
                children[:] = sorted(child for child in children if child not in GENERATED)
                for child in children:
                    source_path(root, Path(directory) / child)
                candidates.extend(Path(directory) / file for file in sorted(files))
        for path in candidates:
            source_path(root, path)
            require(path.is_file(), "unsupported source entry: " + str(path))
            result[path.relative_to(root).as_posix()] = sha256(path)
    require(result, "empty source snapshot")
    return dict(sorted(result.items()))


def artifact(root, ref):
    require(isinstance(ref, dict), "missing evidence reference")
    path = inside(root, ref.get("path"))
    expected = ref.get("sha256", "")
    require(isinstance(expected, str) and re.fullmatch(r"[a-f0-9]{64}", expected), "invalid hash")
    require(path.is_file(), "missing evidence file: " + str(path))
    require(sha256(path) == expected, "hash mismatch: " + str(path))
    return path


def test_scope(scope):
    require(isinstance(scope, dict), "missing pre-run test scope")
    for key in ("expected_suites", "expected_cases"):
        values = scope.get(key)
        require(isinstance(values, list) and values and
                all(isinstance(v, str) and v.strip() for v in values) and
                len(values) == len(set(values)), "invalid test scope: " + key)
    require(all("#" in case and case.partition("#")[2] for case in scope["expected_cases"]),
            "test scope case identity requires classname#name")
    require({c.partition("#")[0] for c in scope["expected_cases"]} == set(scope["expected_suites"]),
            "test scope cases must cover exactly the declared suites")
    return {key: set(scope[key]) for key in ("expected_suites", "expected_cases")}


def junit_results(root, refs, scope, allowed_skips, start, finish):
    require(isinstance(refs, list) and refs, "missing JUnit reports")
    require(isinstance(allowed_skips, dict) and all(isinstance(v, str) and v.strip()
            for v in allowed_skips.values()), "each allowed skip requires a reason")
    suites, identities, skipped = set(), set(), set()
    total = 0
    for ref in refs:
        suite = read_xml(artifact(root, ref))
        require(suite.tag == "testsuite", "JUnit XML must contain a Gradle testsuite")
        name = suite.get("name")
        require(name and name not in suites, "duplicate or unnamed suite")
        suites.add(name)
        timestamp = suite.get("timestamp")
        recorded = stamp(timestamp, junit=True)
        # Only second-precision reports lose the fractional part of suite start.
        seconds_only = re.fullmatch(r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:Z|[+-]\d\d:\d\d)?", timestamp)
        lower = start.replace(microsecond=0) if seconds_only else start
        require(lower <= recorded <= finish,
                "stale JUnit timestamp: " + name)
        cases = suite.findall("testcase")
        require(cases, "empty test suite: " + name)
        require(len(cases) == len(suite.findall(".//testcase")), "nested testcases: " + name)
        require(len(suite.findall(".//skipped")) == len(suite.findall("testcase/skipped")),
                "invalid nested skip: " + name)
        counts = {key: int(suite.get(key, "-1")) for key in ("tests", "failures", "errors", "skipped")}
        require(counts["tests"] == len(cases), "test count mismatch: " + name)
        require(counts["failures"] == counts["errors"] == 0 and
                not suite.findall(".//failure") and not suite.findall(".//error"), "failed test: " + name)
        actual_skips = 0
        for case in cases:
            require(case.get("classname") and case.get("name"), "missing test identity")
            require(case.get("classname") == name, "testcase classname differs from suite: " + name)
            identity = case.get("classname") + "#" + case.get("name")
            require(identity not in identities, "duplicate testcase: " + identity)
            identities.add(identity)
            require(len(case.findall("skipped")) <= 1, "duplicate skip: " + identity)
            if case.find("skipped") is not None:
                require(identity in allowed_skips, "unexplained skip: " + identity)
                skipped.add(identity)
                actual_skips += 1
        require(actual_skips == counts["skipped"], "skip count mismatch: " + name)
        total += len(cases)
    require(suites == scope["expected_suites"], "suite set differs from declared test scope")
    require(identities == scope["expected_cases"], "case set differs from declared test scope")
    require(skipped == set(allowed_skips), "stale skip allowances")
    require(total > len(skipped), "all tests skipped")
    return {"total": total, "passed": total - len(skipped), "skipped": len(skipped), "suites": len(suites)}


def run_log(root, run):
    require(type(run.get("exit_code")) is int and run["exit_code"] == 0, "verification exit code is not zero")
    log = artifact(root, run.get("log")).read_text(encoding="utf-8-sig")
    require(not re.search(r"BUILD FAILED|^> Task .* FAILED\s*$", log, re.MULTILINE), "verification log failed")
    successes = list(re.finditer(r"^BUILD SUCCESSFUL\b", log, re.MULTILINE))
    require(len(successes) == 1, "log needs one completed successful run")
    events = list(re.finditer(r"^> Task (\S+)(?:[ \t]+([^\r\n]*))?\r?$", log, re.MULTILINE))
    require(all(e.start() < successes[0].start() for e in events), "success must follow all task events")
    tasks = run.get("tasks", [])
    require(isinstance(tasks, list) and all(isinstance(t, str) and t.startswith(":") for t in tasks)
            and len(tasks) == len(set(tasks)), "invalid tasks")
    unit_tasks = {":app:testDebugUnitTest", ":app:testPreviewUnitTest"}
    require({":app:lintPreview", ":app:assemblePreview"}.issubset(tasks) and
            unit_tasks.intersection(tasks), "missing verification task")
    for task in tasks:
        matching = [e for e in events if e.group(1) == task]
        require(len(matching) == 1, "task missing or repeated: " + task)
        state = (matching[0].group(2) or "").strip()
        if task in unit_tasks:
            require(not state, "test task must execute in this run: " + task)
        else:
            require(state in {"", "UP-TO-DATE", "FROM-CACHE"}, "task skipped or invalid: " + task)


def check(root, receipt):
    require(isinstance(receipt, dict) and receipt.get("schema") == 1, "unsupported receipt schema")
    start, finish = stamp(receipt.get("started_at")), stamp(receipt.get("finished_at"))
    require(start <= finish <= datetime.now(timezone.utc), "invalid run interval")
    snapshot = read_json(artifact(root, receipt.get("source")))
    require(snapshot.get("schema") == 1 and stamp(snapshot.get("created_at")) <= start,
            "source snapshot must precede test run")
    require(snapshot.get("source_roots") == receipt.get("source_roots"), "source roots changed after snapshot")
    require(snapshot.get("files") == sources(root, receipt.get("source_roots")),
            "source file set or content changed after snapshot")
    scope = test_scope(receipt)
    require(scope == test_scope(snapshot.get("test_scope")), "test scope changed after snapshot")
    run_log(root, receipt.get("run", {}))
    tests = junit_results(root, receipt.get("junit"), scope, receipt.get("allowed_skips"), start, finish)
    lint = read_xml(artifact(root, receipt.get("lint")))
    require(lint.tag == "issues", "invalid lint XML")
    require(all(child.tag == "issue" for child in lint), "invalid lint XML structure")
    issues = lint.findall("issue")
    require(len(issues) == len(lint.findall(".//issue")), "nested lint issues")
    require(all(i.get("severity") in {"Warning", "Information", "Ignore"} for i in issues), "lint error or unknown severity")
    apk = artifact(root, receipt.get("apk"))
    require(apk.stat().st_size > 0, "empty APK")
    device = receipt.get("device", {})
    require(device.get("status") in {"not_run", "recorded"}, "device status must be not_run or recorded")
    if device["status"] == "not_run":
        require(isinstance(device.get("reason"), str) and device["reason"].strip(), "device gap requires reason")
    else:
        require(device.get("evidence"), "device evidence required")
        for ref in device["evidence"]:
            artifact(root, ref)
    return {"evidence_consistent": True, "source_roots": receipt["source_roots"], "tests": tests,
            "lint_warnings": sum(i.get("severity") == "Warning" for i in issues),
            "apk_sha256": receipt["apk"]["sha256"], "device": device,
            "proves_apk_signature_or_device_behavior": False}


def main(argv=None):
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8", errors="backslashreplace")
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    capture = commands.add_parser("snapshot", help="capture source before tests; output must not exist")
    capture.add_argument("--root", type=Path, required=True)
    capture.add_argument("--source-root", action="append", required=True)
    capture.add_argument("--test-scope", type=Path, required=True,
                         help="predeclared JSON expected_suites and expected_cases lists")
    capture.add_argument("--output", type=Path, required=True)
    audit = commands.add_parser("check", help="check relative-path receipt without executing anything")
    audit.add_argument("--root", type=Path, required=True)
    audit.add_argument("--receipt", type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        root = args.root.resolve(strict=True)
        if args.command == "snapshot":
            scope = read_json(args.test_scope)
            test_scope(scope)
            files = sources(root, args.source_root)
            data = {"schema": 1, "created_at": datetime.now(timezone.utc).isoformat(),
                    "files": files, "source_roots": args.source_root, "test_scope": scope}
            with args.output.open("x", encoding="utf-8") as stream:
                json.dump(data, stream, ensure_ascii=False, indent=2)
            print(json.dumps({"source_files": len(data["files"]), "snapshot": str(args.output)}))
        else:
            print(json.dumps(check(root, read_json(args.receipt)), ensure_ascii=False, indent=2))
        return 0
    except (OSError, ValueError, TypeError, KeyError, AttributeError, ET.ParseError) as error:
        print("Android delivery evidence rejected: " + str(error), file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
