"""Exercise F2 proposals and F3 against temporary Git remotes and an in-memory GitHub API."""

from copy import deepcopy
import json
from urllib.parse import parse_qs

import pytest

from coordinate_consumers import BEGIN, END, Consumer, GitHub, confirm, coordinate
from test_update_consumers import COMMIT, DIGEST, OLD_COMMIT, git, make_consumer
from update_consumers import GITLINK, prepare_consumer

BASE = "fixture/base"
REVISION = {"tag": "v2026.2", "commit": COMMIT, "asset_sha256": DIGEST,
            "release_url": "https://example.invalid/test-release/v2026.2"}


class FixtureAPI(GitHub):
    def __init__(self, remotes):
        self.remotes = remotes
        self.revision = REVISION.copy()
        self.pulls = {}
        self.merges = []
        self.created = []
        self.notes = "Existing release notes."
        self.edits = 0
        self.ci = {}
        self.repository_policy = {"allow_auto_merge": False, "allow_merge_commit": True}
        self.fault = lambda repo, endpoint: None

    def current(self, repo, revision):
        assert repo == BASE
        return self.revision

    def api(self, repository, endpoint, *, method="GET", data=None, pages=False, base=False):
        path, _, query = endpoint.partition("?")
        params = parse_qs(query)
        self.fault(repository, endpoint)
        if base:
            assert repository == BASE
            if method == "GET" and path == "releases/tags/v2026.2":
                return {"body": self.notes, "id": 7}
            assert method == "PATCH" and path == "releases/7"
            self.notes = data["body"]
            self.edits += 1
            return {}
        remote, branch = self.remotes[repository]
        if path == "" and method == "GET":
            return {"default_branch": branch, **self.repository_policy}
        if path == f"branches/{branch}" and method == "GET":
            return {"protected": True}
        if path == "pulls" and method == "GET":
            assert params["base"] == [branch]
            return [self.pulls[repository]] if repository in self.pulls else []
        if path == "pulls" and method == "POST":
            assert data["base"] == branch and data["head"] == "base-update/v2026.2"
            assert OLD_COMMIT in data["body"] and COMMIT in data["body"]
            assert REVISION["release_url"] in data["body"]
            self.created.append(repository)
            self.pulls[repository] = {
                "number": 1, "state": "open", "draft": False, "title": data["title"], "body": data["body"],
                "mergeable": True, "mergeable_state": "clean",
                "head": {"repo": {"full_name": repository}, "ref": data["head"]},
                "base": {"repo": {"full_name": repository}, "ref": branch},
            }
            return self.pulls[repository]
        if path == "pulls/1" and method == "GET":
            pr = deepcopy(self.pulls[repository])
            for side in ("head", "base"):
                pr[side]["sha"] = git(remote, "rev-parse", pr[side]["ref"])
            return pr
        if path == "pulls/1/merge" and method == "PUT":
            pr = self.api(repository, "pulls/1")
            assert data["sha"] == pr["head"]["sha"]
            tip = git(remote, "-c", "user.name=Test", "-c", "user.email=test@example.org",
                      "commit-tree", data["sha"] + "^{tree}", "-p", pr["base"]["sha"],
                      "-p", data["sha"], "-m", "Merge fixture PR")
            git(remote, "update-ref", "refs/heads/" + branch, tip, pr["base"]["sha"])
            self.pulls[repository]["state"] = "closed"
            self.merges.append(repository)
            return {"merged": True, "sha": tip}
        if path == "actions/workflows/ci.yml/runs":
            sha, ref = params["head_sha"][0], params["branch"][0]
            assert sha == git(remote, "rev-parse", ref)
            event = "push" if ref == branch else "pull_request"
            assert params["event"] == [event]
            pulls = [self.api(repository, "pulls/1")] if event == "pull_request" else []
            state = self.ci.get(repository, "success")
            if state == "missing":
                return {"workflow_runs": []}
            return {"workflow_runs": [{
                "id": sha, "run_attempt": 2, "head_sha": sha, "head_branch": ref, "event": event, "pull_requests": pulls,
                "head_repository": {"full_name": repository}, "status": "completed",
                "conclusion": "failure" if state == "failure" else "success",
                "html_url": "https://example.invalid/fixture-ci",
            }]}
        if path.startswith("actions/runs/") and path.endswith("/jobs"):
            assert pages
            sha = path.split("/")[2]
            state = self.ci.get(repository, "success")
            return [{"jobs": [{"name": name, "status": "completed",
                               "head_sha": OLD_COMMIT if state == "old-sha" else sha,
                               "conclusion": "skipped" if state == "skipped" else "success"}
                              for name in ["build", "scenario"] if name != state]}]
        raise AssertionError((repository, endpoint, method))


class Distribution:
    def __init__(self, root, monkeypatch, existing):
        monkeypatch.setenv("GIT_ALLOW_PROTOCOL", "file")
        monkeypatch.setenv("GIT_CONFIG_NOSYSTEM", "1")
        monkeypatch.setenv("GIT_CONFIG_GLOBAL", str(root / "empty.gitconfig"))
        self.artifacts = root / "artifacts"
        self.consumers = []
        remotes = {}
        for name, previous in zip(("ptopt", "cablecar"), existing):
            repository = "fixture/" + name
            remote = root / (name + "-remote")
            make_consumer(remote, previous, repository=BASE)
            branch = "test-" + name
            git(remote, "branch", "-M", branch)
            remotes[repository] = remote, branch
            self.consumers.append(Consumer(repository, branch, ("build", "scenario"), root / name, str(remote)))
        self.api = FixtureAPI(remotes)
        self.prepare()

    def prepare(self):
        for c in self.consumers:
            remote, branch = self.api.remotes[c.repository]
            git(remote, "read-tree", branch)
            proposal = prepare_consumer(remote, BASE, REVISION)
            directory = self.artifacts / ("base-update-" + c.repository.split("/")[1])
            directory.mkdir(parents=True, exist_ok=True)
            (directory / "target.json").write_text(json.dumps(proposal))
            patch = git(remote, "diff", "--cached", "--no-ext-diff", "--submodule=short", "--full-index",
                         "--", GITLINK)
            (directory / "gitlink.patch").write_bytes((patch + ("\n" if patch else "")).encode())
            git(remote, "read-tree", branch)

    def run(self, wait=None, *, merge=True):
        return coordinate(self.api, self.consumers, self.artifacts, BASE, REVISION, merge=merge,
                          wait=wait or (lambda _: pytest.fail("unexpected CI wait")))

    def confirm(self, pair):
        confirm(self.api, self.consumers, BASE, REVISION, pair)


@pytest.fixture
def dist(tmp_path, monkeypatch):
    return Distribution(tmp_path, monkeypatch, [OLD_COMMIT, OLD_COMMIT])


@pytest.mark.parametrize("initial", ["missing", "scenario", "blocked"])
def test_wait_for_both_checks_then_confirm_only_landed_commits(dist, initial):
    api = dist.api
    api.ci["fixture/cablecar"] = initial
    if initial == "blocked":
        def require_review(repo, endpoint):
            if repo == "fixture/cablecar" and endpoint == "pulls/1":
                api.pulls[repo]["mergeable_state"] = "blocked"
        api.fault = require_review

    def complete_ci(_):
        assert len(api.created) == 2 and not api.merges and api.edits == 0
        api.ci.clear()
        api.fault = lambda *_: None
        api.pulls["fixture/cablecar"]["mergeable_state"] = "clean"

    pair = dist.run(wait=complete_ci)
    assert api.created == api.merges == ["fixture/ptopt", "fixture/cablecar"]
    assert api.edits == 0
    dist.confirm(pair)
    for repo, sha in pair.items():
        remote, branch = api.remotes[repo]
        assert git(remote, "rev-parse", branch) == sha
        assert git(remote, "ls-tree", sha, "--", GITLINK).startswith("160000 commit " + COMMIT)
        assert sha in api.notes
    assert all(value in api.notes for value in (REVISION["tag"], COMMIT, DIGEST))
    assert api.notes.startswith("Existing release notes.")
    dist.prepare()
    assert dist.run() == pair
    dist.confirm(pair)
    assert api.edits == 1
    assert len(api.created) == len(api.merges) == 2


@pytest.mark.parametrize("state", ["failure", "skipped", "old-sha"])
def test_red_or_invalid_required_check_holds_both_prs(dist, state):
    dist.api.ci["fixture/cablecar"] = state
    with pytest.raises(ValueError, match="fixture/cablecar"):
        dist.run()
    assert len(dist.api.created) == 2
    assert dist.api.merges == [] and dist.api.edits == 0


def test_retry_after_first_merge_reuses_second_pr(dist):
    # Two review deliveries and a later merge delivery must share the same checked PR heads.
    assert dist.run(merge=False) is None
    heads = {c.repository: c.tip("base-update/v2026.2") for c in dist.consumers}
    dist.prepare()
    assert dist.run(merge=False) is None
    assert len(dist.api.created) == 2 and not dist.api.merges and not dist.api.edits
    assert heads == {c.repository: c.tip("base-update/v2026.2") for c in dist.consumers}

    def interrupt(repo, endpoint):
        if repo == "fixture/cablecar" and endpoint.endswith("/merge"):
            raise RuntimeError("interrupted")

    dist.api.fault = interrupt
    with pytest.raises(RuntimeError, match="interrupted"):
        dist.run()
    assert dist.api.merges == ["fixture/ptopt"]
    assert dist.api.edits == 0
    first, second = dist.consumers
    landed = first.tip(first.branch)
    assert first.gitlink(landed, BASE) == COMMIT
    assert second.gitlink(second.tip(second.branch), BASE) == OLD_COMMIT
    dist.api.fault = lambda *_: None
    dist.prepare()
    pair = dist.run()
    assert pair[first.repository] == landed and dist.api.edits == 0
    dist.confirm(pair)
    assert dist.api.merges == dist.api.created == ["fixture/ptopt", "fixture/cablecar"]
    assert dist.api.edits == 1


def test_both_noop_update_existing_note_once(tmp_path, monkeypatch):
    dist = Distribution(tmp_path, monkeypatch, [COMMIT, COMMIT])
    dist.api.notes = f"Notes\n\n{BEGIN}\nold pair\n{END}\nFooter"
    pair = dist.run()
    dist.confirm(pair)
    assert not dist.api.created and not dist.api.merges
    assert dist.api.notes.count(BEGIN) == 1 and "old pair" not in dist.api.notes
    assert dist.api.notes.endswith("\nFooter")


@pytest.mark.parametrize("damage", ["absent", "patch", "target", "previous"])
def test_both_artifacts_verified_before_either_pr(dist, damage):
    directory = dist.artifacts / "base-update-cablecar"
    if damage == "absent":
        (directory / "target.json").unlink()
    elif damage == "patch":
        with (directory / "gitlink.patch").open("a") as patch:
            patch.write("extra diff")
    else:
        path = directory / "target.json"
        data = json.loads(path.read_text())
        if damage == "target":
            data["revision"]["asset_sha256"] = "b" * 64
        else:
            data["previous_commit"] = COMMIT
        path.write_text(json.dumps(data))
    with pytest.raises((ValueError, FileNotFoundError)):
        dist.run()
    assert not dist.api.created and not dist.api.merges


@pytest.mark.parametrize("change", ["new-release", "moved-tag", "asset", "pr-head"])
def test_superseded_or_changed_while_waiting(dist, change):
    dist.api.ci["fixture/ptopt"] = "missing"

    def change_state(_):
        dist.api.ci.clear()
        if change == "pr-head":
            remote, branch = dist.api.remotes["fixture/cablecar"]
            git(remote, "update-ref", "refs/heads/base-update/v2026.2", git(remote, "rev-parse", branch))
        else:
            key = {"new-release": "tag", "moved-tag": "commit", "asset": "asset_sha256"}[change]
            dist.api.revision[key] = {"tag": "v2026.3", "commit": OLD_COMMIT, "asset_sha256": "b" * 64}[key]

    with pytest.raises(ValueError, match="changed"):
        dist.run(wait=change_state)
    assert not dist.api.merges and dist.api.edits == 0


def test_late_delivery_does_nothing(tmp_path, monkeypatch):
    dist = Distribution(tmp_path, monkeypatch, [COMMIT, COMMIT])
    tips = [c.tip(c.branch) for c in dist.consumers]
    old = {"tag": "v2026.1", "commit": OLD_COMMIT, "asset_sha256": "1" * 64,
           "release_url": "https://example.invalid/test-release/v2026.1"}
    with pytest.raises(ValueError, match="release changed"):
        coordinate(dist.api, dist.consumers, dist.artifacts, BASE, old, merge=True)
    assert not dist.api.created and not dist.api.merges and not dist.api.edits
    assert tips == [c.tip(c.branch) for c in dist.consumers]


def test_confirmation_reads_actual_gitlinks(tmp_path, monkeypatch):
    dist = Distribution(tmp_path, monkeypatch, [COMMIT, OLD_COMMIT])
    # The first branch matches. Even an authentic second branch SHA can contain the wrong gitlink.
    pair = {repo: git(remote, "rev-parse", branch) for repo, (remote, branch) in dist.api.remotes.items()}
    with pytest.raises(ValueError, match="Unconfirmed gitlink"):
        dist.confirm(pair)
    assert dist.api.edits == 0

def test_ci_for_another_pr_cannot_release_either_merge(dist, monkeypatch):
    request = dist.api.api

    def wrong_pr(repo, endpoint, **kwargs):
        response = request(repo, endpoint, **kwargs)
        if repo == "fixture/cablecar" and endpoint.startswith("actions/workflows/"):
            response["workflow_runs"][0]["pull_requests"][0]["number"] += 1
        return response

    monkeypatch.setattr(dist.api, "api", wrong_pr)
    with pytest.raises(ValueError, match="current PR"):
        dist.run()
    assert len(dist.api.created) == 2 and not dist.api.merges


def test_new_release_after_first_merge_keeps_second_open(dist):
    def publish():
        if dist.api.merges:
            dist.api.revision["tag"] = "v2026.3"

    dist.api.fault = lambda *_: publish()
    with pytest.raises(ValueError, match="release changed"):
        dist.run()
    assert dist.api.merges == ["fixture/ptopt"] and dist.api.edits == 0


def test_review_checks_both_prs_without_merging_or_confirming(dist):
    dist.api.ci["fixture/cablecar"] = "missing"

    def complete_ci(_):
        assert len(dist.api.created) == 2
        assert dist.api.merges == []
        dist.api.pulls["fixture/cablecar"]["mergeable_state"] = "blocked"
        dist.api.ci.clear()

    assert dist.run(wait=complete_ci, merge=False) is None
    assert len(dist.api.created) == 2
    assert dist.api.merges == [] and dist.api.edits == 0


def test_merge_requires_repository_settings_before_opening_prs(dist):
    dist.api.repository_policy["allow_merge_commit"] = False
    with pytest.raises(ValueError, match="fixture/ptopt.*merge commits"):
        dist.run()
    assert dist.api.created == [] and dist.api.merges == []


def test_separately_armed_pull_cannot_enter_coordinated_merge(dist):
    dist.api.repository_policy["allow_auto_merge"] = True
    assert dist.run(merge=False) is None
    dist.api.pulls["fixture/cablecar"]["auto_merge"] = {"merge_method": "merge"}
    with pytest.raises(ValueError, match="separately armed auto-merge"):
        dist.run()
    assert not dist.api.merges and not dist.api.edits


def test_jobs_must_come_from_the_completed_workflow_attempt(dist):
    requests = []
    dist.api.fault = lambda repo, endpoint: requests.append((repo, endpoint))
    dist.run(merge=False)
    for repo in dist.api.remotes:
        assert any(
            repository == repo and "/attempts/2/jobs?" in endpoint
            for repository, endpoint in requests
        )
    assert dist.api.merges == []
