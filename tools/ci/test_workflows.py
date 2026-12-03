"""Tests for the parts of the workflows that decide whether a check may pass without its work.

There is no YAML parser here: jobs and steps are found by their indentation.
"""

import os
import re
import subprocess
import tempfile
import textwrap
import unittest
from pathlib import Path

WORKFLOWS = Path(__file__).resolve().parents[2] / ".github/workflows"
BUILD = (WORKFLOWS / "build.yml").read_text()
RELEASE = (WORKFLOWS / "release.yml").read_text()

ANDROID = ("build", "lint", "ktlint", "detekt", "screenshot-tools")
ALWAYS = ("site", "gitleaks")
GUARD = "steps.changes.outputs.site-only != 'true'"


def job(name):
    found = re.search(rf"^  {name}:\n(.*?)(?=^  \S|\Z)", BUILD, re.M | re.S)
    return found[1] if found else ""


def steps(text):
    return re.split(r"^      - ", text.split("    steps:\n")[1], flags=re.M)[1:]


class SkippingTest(unittest.TestCase):
    def test_every_job_is_listed_here(self):
        jobs = re.findall(r"^  ([\w-]+):\n    name:", BUILD, re.M)
        self.assertCountEqual(jobs, ANDROID + ALWAYS)

    def test_android_jobs_detect_first_and_guard_every_other_step(self):
        for name in ANDROID:
            checkout, detect, *work = steps(job(name))
            with self.subTest(name):
                self.assertIn("actions/checkout", checkout)
                self.assertIn("fetch-depth: 2", checkout)
                self.assertIn("id: changes", detect)
                self.assertIn("run: tools/ci/site-only.sh", detect)
                self.assertIn("continue-on-error: true", detect)
                self.assertIn("BEFORE: ${{ github.event.before }}", detect)
                self.assertTrue(work)
            for step in work:
                with self.subTest(f"{name}: {step.splitlines()[0]}"):
                    condition = re.search(r"^ +if: (.*)", step, re.M)
                    self.assertTrue(condition, "no if:")
                    # failure() is only true after a guarded step ran and failed.
                    self.assertTrue(GUARD in condition[1] or condition[1] == "failure()", condition[1])

    def test_no_job_is_skipped_by_another(self):
        # GitHub counts a skipped required check as passed, so a job skipped because the one it
        # needs failed would let a PR in untested.
        for name in ANDROID + ALWAYS:
            with self.subTest(name):
                self.assertNotRegex(job(name), r"(?m)^    (if|needs):")

    def test_the_other_jobs_never_skip(self):
        for name in ALWAYS:
            with self.subTest(name):
                self.assertNotIn("site-only", job(name))


class ReleaseTest(unittest.TestCase):
    """Runs release.yml's own step with a stub gh and git."""

    def stub(self, folder, name, body):
        path = Path(folder) / name
        path.write_text("#!/bin/sh\n" + body)
        path.chmod(0o755)

    def trusts_build(self, tests_step, conclusion="success", steps_exit=0):
        block = re.search(r"id: build\n.*?run: \|\n(.*?)\n\n", RELEASE, re.S)[1]
        with tempfile.TemporaryDirectory() as tmp:
            self.stub(
                tmp,
                "gh",
                'case "$2" in\n'
                f"  */check-runs*) echo 'completed {conclusion} https://example.com/job/7 7' ;;\n"
                f"  */actions/jobs/7) echo '{tests_step}'; exit {steps_exit} ;;\n"
                "  *) exit 1 ;;\n"
                "esac\n",
            )
            self.stub(tmp, "git", "echo abc\n")
            output = Path(tmp) / "output"
            output.write_text("")
            result = subprocess.run(
                ["bash", "-e", "-c", textwrap.dedent(block)],
                env=dict(
                    os.environ,
                    PATH=f"{tmp}{os.pathsep}{os.environ['PATH']}",
                    GITHUB_OUTPUT=str(output),
                    GITHUB_REPOSITORY="o/r",
                ),
                capture_output=True,
                text=True,
            )
            self.assertEqual(result.returncode, 0, result.stderr)
            return output.read_text() == "passed=true\n"

    def test_a_passed_build_that_ran_the_tests(self):
        self.assertTrue(self.trusts_build("success"))

    def test_a_passed_build_that_skipped_the_tests(self):
        self.assertFalse(self.trusts_build("skipped"))

    def test_a_passed_build_with_no_such_step(self):
        self.assertFalse(self.trusts_build(""))

    def test_a_failed_build(self):
        self.assertFalse(self.trusts_build("success", conclusion="failure"))

    def test_steps_that_cannot_be_read(self):
        self.assertFalse(self.trusts_build("success", steps_exit=1))

    def test_the_step_it_reads_is_the_one_build_runs(self):
        self.assertIn('select(.name == "Unit tests")', RELEASE)
        self.assertIn("name: Unit tests\n", job("build"))

    def test_both_workflows_may_read_the_steps(self):
        # A called workflow can't have more than its caller grants.
        for name in ("release.yml", "release-please.yml"):
            with self.subTest(name):
                self.assertIn("actions: read", (WORKFLOWS / name).read_text())


if __name__ == "__main__":
    unittest.main()
