import pytest

from local_consumer_updates import check_consumers
from coordinate_consumers import Consumer
from test_update_consumers import COMMIT, DIGEST, GITLINK, OLD_COMMIT, PLAN_ASSET, PLANS, REPOSITORY
from test_update_consumers import git, make_consumer, release


def release_reader(plans=PLANS, metadata_digest=DIGEST):
    metadata = release()
    metadata["assets"][1]["digest"] = f"sha256:{metadata_digest}"
    endpoints = {
        "releases?per_page=100": [[metadata]],
        "git/ref/tags/v2026.2": {
            "ref": "refs/tags/v2026.2",
            "object": {"type": "commit", "sha": COMMIT},
        },
    }
    downloads = []

    def api(endpoint, *, paginate=False):
        return endpoints[endpoint]

    def download(endpoint, destination):
        downloads.append(endpoint)
        data = {
            "releases/assets/7": f"{DIGEST}  {PLAN_ASSET}\n".encode(),
            "releases/assets/8": plans,
        }
        destination.write_bytes(data[endpoint])

    return api, download, downloads


def consumer(tmp_path, name, branch, gitlink):
    source = tmp_path / name
    make_consumer(source, gitlink)
    git(source, "branch", "-M", branch)
    return source, Consumer(f"TUBS-IVS/{name}", branch, (), tmp_path / f"{name}.git", str(source))


def test_matching_default_branches_only_download_checksum(tmp_path, capsys):
    _, ptopt = consumer(tmp_path, "ptopt", "master", COMMIT)
    _, cablecar = consumer(tmp_path, "cablecar", "main", COMMIT)
    api, download, downloads = release_reader()
    output = tmp_path / "proposals"

    assert check_consumers(api, download, (ptopt, cablecar), output=output) == 0

    assert downloads == ["releases/assets/7"]
    assert not output.exists()
    report = capsys.readouterr().out
    assert "UP_TO_DATE v2026.2" in report
    assert "TUBS-IVS/ptopt master" in report
    assert "TUBS-IVS/cablecar main" in report


def test_old_default_branch_gets_a_gitlink_only_patch_after_full_verification(tmp_path):
    _, ptopt = consumer(tmp_path, "ptopt", "master", COMMIT)
    source, cablecar = consumer(tmp_path, "cablecar", "main", OLD_COMMIT)
    base_commit = git(source, "rev-parse", "HEAD")
    api, download, downloads = release_reader()
    output = tmp_path / "proposals"

    assert check_consumers(api, download, (ptopt, cablecar)) == 3
    assert "releases/assets/8" not in downloads
    assert check_consumers(api, download, (ptopt, cablecar), output=output) == 3

    assert downloads.count("releases/assets/8") == 1
    assert sorted(path.name for path in output.iterdir()) == ["base-update-cablecar"]
    # The existing coordinator must independently reproduce the proposal.
    revision = {"tag": "v2026.2", "commit": COMMIT, "asset_sha256": DIGEST,
                "release_url": release()["html_url"]}
    assert cablecar.proposal(output, REPOSITORY, revision)[:2] == (base_commit, OLD_COMMIT)
    patch = output / "base-update-cablecar" / "gitlink.patch"
    git(source, "apply", "--cached", str(patch))
    assert git(source, "diff", "--cached", "--name-only") == GITLINK
    assert git(source, "ls-files", "--stage", "--", GITLINK) == f"160000 {COMMIT} 0\t{GITLINK}"
    assert git(source, "rev-parse", "HEAD") == base_commit


@pytest.mark.parametrize(
    "plans, metadata_digest, error",
    [(b"corrupt asset", DIGEST, "SHA-256 mismatch"),
     (PLANS, "0" * 64, "GitHub SHA-256")],
)
def test_checksum_mismatch_leaves_no_proposals(tmp_path, plans, metadata_digest, error):
    _, cablecar = consumer(tmp_path, "cablecar", "main", OLD_COMMIT)
    api, download, _ = release_reader(plans, metadata_digest)
    output = tmp_path / "proposals"

    with pytest.raises(ValueError, match=error):
        check_consumers(api, download, (cablecar,), output=output)

    assert not output.exists()
