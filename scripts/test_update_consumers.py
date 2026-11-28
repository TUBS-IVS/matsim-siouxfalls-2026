import hashlib
from pathlib import Path
import subprocess

import pytest

from update_consumers import PLAN_ASSET, prepare_consumer, resolve_revision, select_release

REPOSITORY = "TUBS-IVS/matsim-siouxfalls-2026"
COMMIT = "0badf159c7f749d7cb7e4c8c930585dc52abc50c"
ANNOTATED_TAG = "a" * 40
PLANS = b"representative release asset"
DIGEST = hashlib.sha256(PLANS).hexdigest()
GITLINK = "scenarios/siouxfalls-2026"
CONTRIB_LINK = "external/matsim-cablecar"
OLD_COMMIT = "1" * 40


def release(tag="v2026.2", **overrides):
    return {
        "tag_name": tag,
        "draft": False,
        "prerelease": False,
        "published_at": "2026-11-18T00:00:00Z",
        "html_url": f"https://github.com/{REPOSITORY}/releases/tag/{tag}",
        "assets": [
            {"name": "SHA256SUMS", "id": 7, "state": "uploaded"},
            {"name": PLAN_ASSET, "id": 8, "state": "uploaded"},
        ],
        **overrides,
    }


def test_selects_newest_numbered_stable_release():
    releases = [
        release("v2026.2"),
        release("v2026.10"),
        release("v2026.11", draft=True),
        release("v2026.12", prerelease=True),
        release("v2026.13", published_at=None),
        release("2027.1-SNAPSHOT"),
    ]
    assert select_release(releases, "v2026.10") == releases[1]


@pytest.mark.parametrize(
    "tag, message",
    [
        ("v2026.1", "superseded"),
        ("v2026.3", "published stable release"),
        ("v2026.4", "published stable release"),
        ("v2026.5", "published stable release"),
        ("v2026.6", "published stable release"),
        ("2027.1-SNAPSHOT", "Invalid release tag"),
        ("v2026.2\n", "Invalid release tag"),
    ],
)
def test_rejects_unsuitable_requested_release(tag, message):
    releases = [
        release("v2026.1"),
        release(),
        release("v2026.4", draft=True),
        release("v2026.5", prerelease=True),
        release("v2026.6", published_at=None),
    ]
    with pytest.raises(ValueError, match=message):
        select_release(releases, tag)


def resolve(metadata, sums=None, plans=PLANS, ref_type="tag"):
    if sums is None:
        sums = f"{DIGEST}  {PLAN_ASSET}\n"
    endpoints = {
        "releases?per_page=100": [[metadata]],
        "git/ref/tags/v2026.2": {
            "ref": "refs/tags/v2026.2",
            "object": {"type": ref_type, "sha": ANNOTATED_TAG if ref_type == "tag" else COMMIT},
        },
        f"git/tags/{ANNOTATED_TAG}": {"object": {"type": "commit", "sha": COMMIT}},
    }
    downloaded = []

    def download(endpoint, destination):
        assert endpoint not in downloaded
        downloaded.append(endpoint)
        data = {"releases/assets/7": sums.encode(), "releases/assets/8": plans}
        destination.write_bytes(data[endpoint])

    def api(endpoint, *, paginate=False):
        assert paginate == endpoint.startswith("releases?")
        return endpoints.pop(endpoint)

    return resolve_revision("v2026.2", api, download)


@pytest.mark.parametrize("ref_type", ["tag", "commit"])
def test_resolves_verified_release_with_annotated_or_lightweight_tag(ref_type):
    assert resolve(release(target_commitish="main"), ref_type=ref_type) == {
        "tag": "v2026.2",
        "commit": COMMIT,
        "asset_sha256": DIGEST,
        "release_url": f"https://github.com/{REPOSITORY}/releases/tag/v2026.2",
    }


@pytest.mark.parametrize(
    "sums, plans, ref_type, message",
    [
        ("", PLANS, "tag", "SHA256SUMS"),
        (f"invalid  {PLAN_ASSET}\n", PLANS, "tag", "SHA256SUMS"),
        (f"{DIGEST}  {PLAN_ASSET}\n" * 2, PLANS, "tag", "SHA256SUMS"),
        (None, b"different bytes", "tag", "SHA-256 mismatch"),
        (None, PLANS, "tree", "does not resolve to a commit"),
    ],
)
def test_rejects_invalid_release_revision(sums, plans, ref_type, message):
    with pytest.raises(ValueError, match=message):
        resolve(release(), sums, plans, ref_type)


@pytest.mark.parametrize(
    "assets",
    [
        [],
        [{"name": "SHA256SUMS", "id": 7, "state": "new"}],
        [{"name": "SHA256SUMS", "id": 7, "state": "uploaded"}],
    ],
)
def test_rejects_missing_or_unready_assets(assets):
    with pytest.raises(ValueError, match="uploaded asset"):
        resolve(release(assets=assets))


def git(repo, *args):
    return subprocess.check_output(["git", "-C", str(repo), *args], text=True).strip()


def make_consumer(repo, existing_commit, repository=REPOSITORY):
    repo.mkdir()
    git(repo, "init", "-q")
    (repo / ".gitmodules").write_text(
        f'[submodule "{GITLINK}"]\n\tpath = {GITLINK}\n'
        f'\turl = https://github.com/{repository}.git\n',
        encoding="utf-8",
    )
    git(repo, "add", ".gitmodules")
    git(repo, "update-index", "--add", "--cacheinfo", f"160000,{OLD_COMMIT},{CONTRIB_LINK}")
    if existing_commit:
        git(repo, "update-index", "--add", "--cacheinfo", f"160000,{existing_commit},{GITLINK}")
    git(repo, "-c", "user.name=Test", "-c", "user.email=test@example.org", "commit", "-qm", "Fixture")


@pytest.mark.parametrize("repo_name,branch", [("ptopt", "master"), ("cablecar", "main")])
@pytest.mark.parametrize("existing_commit", [OLD_COMMIT, COMMIT])
def test_prepares_only_the_base_gitlink(tmp_path, repo_name, branch, existing_commit):
    repo = tmp_path / repo_name
    make_consumer(repo, existing_commit)
    git(repo, "branch", "-M", branch)
    head = git(repo, "rev-parse", "HEAD")
    revision = resolve(release())
    assert prepare_consumer(repo, REPOSITORY, revision) == {
        "base_commit": head,
        "previous_commit": existing_commit,
        "changed": existing_commit != COMMIT,
        "revision": revision,
    }
    staged = git(repo, "diff", "--cached", "--name-only")
    assert staged == (GITLINK if existing_commit != COMMIT else "")
    assert git(repo, "ls-files", "--stage", "--", GITLINK) == f"160000 {COMMIT} 0\t{GITLINK}"
    assert git(repo, "ls-files", "--stage", "--", CONTRIB_LINK) == f"160000 {OLD_COMMIT} 0\t{CONTRIB_LINK}"
    assert git(repo, "rev-parse", "HEAD") == head


def test_refuses_missing_base_submodule(tmp_path):
    repo = tmp_path / "consumer"
    make_consumer(repo, None)
    with pytest.raises(ValueError, match="existing gitlink"):
        prepare_consumer(repo, REPOSITORY, resolve(release()))


def test_refuses_existing_staged_changes(tmp_path):
    repo = tmp_path / "consumer"
    make_consumer(repo, OLD_COMMIT)
    (repo / "unrelated.txt").touch()
    git(repo, "add", "unrelated.txt")
    with pytest.raises(ValueError, match="index is not clean"):
        prepare_consumer(repo, REPOSITORY, resolve(release()))
    assert git(repo, "diff", "--cached", "--name-only") == "unrelated.txt"
