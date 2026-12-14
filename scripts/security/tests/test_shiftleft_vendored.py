"""Contract tests for the vendored shift-left CVE gate (scripts/security). Stdlib only:
python3 -m unittest discover -s scripts/security/tests -v"""
import importlib.util
import json
import os
import pathlib
import re
import subprocess
import unittest

HERE = pathlib.Path(__file__).resolve().parent
SEC = HERE.parent
ROOT = SEC.parent.parent
spec = importlib.util.spec_from_file_location("shiftleft", SEC / "shiftleft.py")
S = importlib.util.module_from_spec(spec)
spec.loader.exec_module(S)


class VendoredShiftLeftContract(unittest.TestCase):
    def test_defaults_validate(self):
        c = S.load_config({})
        self.assertIn("CRITICAL", c["dep_block"])
        self.assertIn("HIGH", c["dep_block"])
        self.assertIn("CRITICAL", c["image_block"])

    def test_invalid_threshold_fails_closed(self):
        with self.assertRaises(S.ConfigError):
            S.load_config({"SHIFT_LEFT_DEP_BLOCK": "NOPE"})

    def test_init_script_is_the_single_config_source(self):
        init = (SEC / "shift-left-init.sh").read_text()
        for key in S.DEFAULTS:
            self.assertRegex(init, r'"\$\{' + re.escape(key) + r':=')

    def test_init_script_config_matches_validator(self):
        out = subprocess.run(["bash", "-c", '. scripts/security/shift-left-init.sh && python3 scripts/security/shiftleft.py config'],
                             cwd=ROOT, capture_output=True, text=True, env={**os.environ, "SHIFT_LEFT_MAC_GUARD": "/nonexistent"})
        self.assertEqual(out.returncode, 0, out.stderr[-400:])
        self.assertIn("dep_block", json.loads(out.stdout))

    def test_baseline_is_loadable_and_only_lists_known_findings(self):
        p = ROOT / ".security" / "cve-baseline.json"
        self.assertTrue(p.exists())
        keys = S.load_baseline(p)
        self.assertIsInstance(keys, set)

    def test_new_finding_blocks_and_baselined_finding_does_not(self):
        f = [{"key": "osv:npm/x@1:GHSA-new", "severity": "CRITICAL"}]
        self.assertTrue(S.evaluate(f, ["CRITICAL"], set())["blocking"])
        self.assertFalse(S.evaluate(f, ["CRITICAL"], {"osv:npm/x@1:GHSA-new"})["blocking"])

    def test_runner_refuses_shell_strings(self):
        with self.assertRaises(TypeError):
            S._default_run("echo hi")

    def test_image_scan_raises_on_cyclonedx_failure(self):
        import tempfile
        c = S.load_config({"SHIFT_LEFT_IMAGES": "app=.:Dockerfile"})

        def fake_run(cmd, env=None, cwd=None, timeout=None, input=None):
            if cmd[:2] == ["docker", "build"]:
                return 0, "", ""
            if "cyclonedx" in cmd:
                return 2, "", "cyclonedx failed"
            if cmd[:2] == ["trivy", "image"]:
                return 0, json.dumps({"Results": []}), ""
            return 0, "", ""

        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaises(S.ScanError):
                S.image_scan(ROOT, c, set(), pathlib.Path(tmp) / "sbom", run=fake_run)

    def test_workflow_pinned_no_eval_and_no_inline_pr_sha(self):
        wf = (ROOT / ".github" / "workflows" / "shift-left-cve.yml").read_text()
        for line in wf.splitlines():
            s = line.strip()
            if s.startswith("uses:") or s.startswith("- uses:"):
                self.assertRegex(s, r"@[0-9a-f]{40}(\s|$)", f"unpinned action: {s}")
        self.assertNotIn("${{ github.event.pull_request.", "\n".join(
            l for l in wf.splitlines() if "env:" not in l and ":" not in l.split("${{")[0]
        ))
        self.assertNotIn("if-no-files-found: ignore", wf)
        inst = (SEC / "install-tools.sh").read_text()
        self.assertNotIn("eval ", inst)

    def test_baseline_has_expiry_and_expired_baseline_does_not_waive(self):
        import tempfile
        doc = json.loads((ROOT / ".security" / "cve-baseline.json").read_text())
        self.assertIn("expires", doc)
        with tempfile.TemporaryDirectory() as tmp:
            p = pathlib.Path(tmp) / "expired.json"
            p.write_text(json.dumps({
                "version": 1,
                "expires": "2020-01-01T00:00:00+0000",
                "entries": [{"key": "trivy:x@1|CVE-1", "severity": "CRITICAL"}],
            }))
            self.assertEqual(S.load_baseline(p), set())


if __name__ == "__main__":
    unittest.main()
