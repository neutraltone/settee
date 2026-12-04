"""Tests for tools/ci/site-only.sh, run as the workflows run it, in real git repositories.

The expensive mistake is saying a change is site-only when it isn't: the required checks would pass
with nothing tested. So every doubtful case here must answer no.
"""

import os
import subprocess
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parent / "site-only.sh"


class SiteOnlyTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name) / "repo"
        self.dir.mkdir()
        self.output = Path(tmp.name) / "output"
        # Git sets GIT_DIR and friends when it runs a hook, which would point these at the real repo.
        self.env = {k: v for k, v in os.environ.items() if not k.startswith(("GIT_", "GITHUB_"))}
        self.env.update(
            GIT_CONFIG_GLOBAL="/dev/null",
            GIT_AUTHOR_NAME="t",
            GIT_AUTHOR_EMAIL="t@example.com",
            GIT_COMMITTER_NAME="t",
            GIT_COMMITTER_EMAIL="t@example.com",
        )
        self.git("init", "-q", "-b", "main")
        self.start = self.commit("app/Main.kt", "site/index.md")

    def git(self, *args):
        return subprocess.run(
            ["git", *args], cwd=self.dir, env=self.env, check=True, capture_output=True, text=True
        ).stdout.strip()

    def commit(self, *files, content="x"):
        for name in files:
            path = self.dir / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f"{content} {name}")
        return self.commit_all()

    def commit_all(self):
        self.git("add", "-A")
        self.git("commit", "-qm", "c")
        return self.git("rev-parse", "HEAD")

    def pr(self, *files):
        """Leaves HEAD where a pull_request checkout does: on the merge of the branch into main."""
        self.git("checkout", "-qb", "branch")
        for name in files:
            self.commit(name, content="changed")
        self.merge()

    def merge(self):
        self.git("checkout", "-q", "main")
        self.git("merge", "-q", "--no-ff", "-m", "merge", "branch")

    def says_site_only(self, event="pull_request", before="", cwd=None):
        self.output.write_text("")
        result = subprocess.run(
            [SCRIPT],
            cwd=cwd or self.dir,
            env=dict(self.env, GITHUB_EVENT_NAME=event, BEFORE=before, GITHUB_OUTPUT=str(self.output)),
            capture_output=True,
            text=True,
        )
        # Either answer is a normal exit, so the step is red only when detection itself broke.
        self.assertEqual(result.returncode, 0, result.stderr)
        answer = self.output.read_text()
        self.assertIn(answer, ("", "site-only=true\n"))
        return answer != ""

    def test_a_pr_that_only_touches_site(self):
        self.pr("site/index.md", "site/content/docs/install.md")
        self.assertTrue(self.says_site_only())

    def test_a_pr_that_touches_the_app(self):
        self.pr("app/Main.kt")
        self.assertFalse(self.says_site_only())

    def test_a_pr_that_touches_both(self):
        self.pr("site/index.md", "app/Main.kt")
        self.assertFalse(self.says_site_only())

    def test_the_privacy_page_is_outside_site(self):
        self.pr("docs/PRIVACY.md")
        self.assertFalse(self.says_site_only())

    def test_names_that_only_look_like_site(self):
        for name in ("sites/a", "site.md", "app/site/a"):
            with self.subTest(name):
                self.git("checkout", "-q", "-B", "branch", self.start)
                self.commit(name)
                self.git("checkout", "-q", "-B", "main", self.start)
                self.merge()
                self.assertFalse(self.says_site_only())

    def test_odd_names_in_site(self):
        self.pr("site/café page.md", "site/two\nlines.md")
        self.assertTrue(self.says_site_only())

    def test_an_odd_name_outside_site(self):
        self.pr("x\nsite/a")
        self.assertFalse(self.says_site_only())

    def test_a_file_moved_from_the_app_into_site(self):
        self.git("checkout", "-qb", "branch")
        self.git("mv", "app/Main.kt", "site/Main.kt")
        self.commit_all()
        self.merge()
        self.assertFalse(self.says_site_only())

    def test_a_file_deleted_from_the_app(self):
        self.git("checkout", "-qb", "branch")
        self.git("rm", "-q", "app/Main.kt")
        self.commit_all()
        self.merge()
        self.assertFalse(self.says_site_only())

    def test_app_commits_already_on_main_are_not_the_prs(self):
        self.git("checkout", "-qb", "branch")
        self.commit("site/new.md")
        self.git("checkout", "-q", "main")
        self.commit("app/Main.kt", content="main moved on")
        self.git("merge", "-q", "--no-ff", "-m", "merge", "branch")
        self.assertTrue(self.says_site_only())

    def test_a_pr_checkout_that_is_not_a_merge(self):
        self.commit("site/index.md", content="changed")
        self.assertFalse(self.says_site_only())

    def test_a_pr_that_changes_nothing(self):
        self.git("checkout", "-qb", "branch")
        self.git("commit", "-q", "--allow-empty", "-m", "empty")
        self.merge()
        self.assertFalse(self.says_site_only())

    def test_the_two_commit_clone_the_workflow_makes(self):
        self.pr("site/index.md")
        clone = self.dir.parent / "clone"
        self.git("clone", "-q", "--depth", "2", f"file://{self.dir}", str(clone))
        self.assertTrue(self.says_site_only(cwd=clone))

    def test_a_clone_without_the_base(self):
        self.pr("site/index.md")
        clone = self.dir.parent / "clone"
        self.git("clone", "-q", "--depth", "1", f"file://{self.dir}", str(clone))
        self.assertFalse(self.says_site_only(cwd=clone))

    def test_a_push_of_one_site_commit(self):
        self.commit("site/index.md", content="changed")
        self.assertTrue(self.says_site_only("push", self.start))

    def test_a_push_of_one_app_commit(self):
        self.commit("app/Main.kt", content="changed")
        self.assertFalse(self.says_site_only("push", self.start))

    def test_a_push_whose_last_commit_is_site_but_not_its_first(self):
        self.commit("app/Main.kt", content="changed")
        self.commit("site/index.md", content="changed")
        self.assertFalse(self.says_site_only("push", self.start))

    def test_a_push_without_a_usable_before(self):
        self.commit("site/index.md", content="changed")
        for before in ("", "0" * 40, "f" * 40):
            with self.subTest(before):
                self.assertFalse(self.says_site_only("push", before))

    def test_other_events_do_everything(self):
        self.pr("site/index.md")
        for event in ("workflow_dispatch", "schedule", ""):
            with self.subTest(event):
                self.assertFalse(self.says_site_only(event, self.start))

    def test_outside_a_repository(self):
        with tempfile.TemporaryDirectory() as empty:
            self.assertFalse(self.says_site_only(cwd=empty))


if __name__ == "__main__":
    unittest.main()
