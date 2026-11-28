"""Check the latest published Sioux Falls release and optionally prepare local Git patches."""

import argparse
from dataclasses import dataclass
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory

from coordinate_consumers import Consumer
from update_consumers import (
    GIT_SHA,
    find_release,
    github_release_reader,
    release_revision,
    verify_assets,
)

BASE_REPOSITORY = "TUBS-IVS/matsim-siouxfalls-2026"
CONSUMER_REPOSITORIES = ("TUBS-IVS/matsim-siouxfalls-ptopt", "TUBS-IVS/matsim-siouxfalls-cablecar")
UPDATE_AVAILABLE = 3


@dataclass
class ConsumerRevision:
    consumer: Consumer
    branch: str
    commit: str
    gitlink: str


def read_default_branch(consumer):
    entries = consumer.git("ls-remote", "--symref", "origin", "HEAD").splitlines()
    if len(entries) == 2:
        ref, head = (entry.split("\t") for entry in entries)
        if (len(ref) == len(head) == 2 and ref[1] == head[1] == "HEAD"
                and ref[0].startswith("ref: refs/heads/") and GIT_SHA.fullmatch(head[0])):
            commit = head[0]
            consumer.fetch(commit)
            return ConsumerRevision(
                consumer, ref[0].removeprefix("ref: refs/heads/"), commit,
                consumer.gitlink(commit, BASE_REPOSITORY),
            )
    raise ValueError(f"{consumer.repository}: could not resolve the default branch and its commit")


def write_patches(output, changes, revision):
    output.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=output.parent) as directory:
        proposals = Path(directory, "proposals")
        proposals.mkdir()
        for change in changes:
            consumer = change.consumer
            proposal = proposals / f"base-update-{consumer.repository.split('/')[1]}"
            proposal.mkdir()
            consumer.stage(change.commit, revision["commit"])
            patch = consumer.git("diff", "--cached", "--no-ext-diff", "--no-color",
                                 "--submodule=short", "--full-index", change.commit)
            (proposal / "gitlink.patch").write_bytes(patch.encode("utf-8"))
            target = {
                "repository": consumer.repository,
                "default_branch": change.branch,
                "base_commit": change.commit,
                "previous_commit": change.gitlink,
                "changed": True,
                "revision": revision,
            }
            (proposal / "target.json").write_text(json.dumps(target, indent=2) + "\n", encoding="utf-8")
        proposals.rename(output)


def check_consumers(api, download, consumers, *, output=None):
    release = find_release(api)
    revision = release_revision(release, api, download, metadata_only=True)
    observations = [read_default_branch(consumer) for consumer in consumers]
    changes = [observation for observation in observations if observation.gitlink != revision["commit"]]

    status = "UPDATE_AVAILABLE" if changes else "UP_TO_DATE"
    verification = "metadata"
    if changes and output is not None:
        if output.exists():
            raise ValueError(f"Patch output already exists: {output}")
        if verify_assets(release, download) != revision["asset_sha256"]:
            raise ValueError("Release asset SHA-256 changed during verification")
        write_patches(output, changes, revision)
        status = "PATCHES_PREPARED"
        verification = "download"

    print(f"{status} {revision['tag']} commit={revision['commit']} "
          f"sha256={revision['asset_sha256']} verification={verification}")
    for observation in observations:
        state = "MATCH" if observation.gitlink == revision["commit"] else "UPDATE"
        print(f"{state} {observation.consumer.repository} {observation.branch} "
              f"commit={observation.commit} gitlink={observation.gitlink}")
    if status == "PATCHES_PREPARED":
        print(f"patches={output}")
    return UPDATE_AVAILABLE if changes else 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--prepare", type=Path, metavar="DIRECTORY",
                        help="write verified gitlink-only proposals to a new directory")
    args = parser.parse_args()
    os.environ.update(GH_PROMPT_DISABLED="1", GIT_TERMINAL_PROMPT="0", GCM_INTERACTIVE="never")
    # Git hooks can export paths pointing at the caller's checkout and index.
    for name in ("GIT_DIR", "GIT_COMMON_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE",
                 "GIT_OBJECT_DIRECTORY", "GIT_ALTERNATE_OBJECT_DIRECTORIES", "GIT_NAMESPACE"):
        os.environ.pop(name, None)
    try:
        with TemporaryDirectory() as directory:
            consumers = [
                Consumer(repo, None, (), Path(directory, repo.split("/")[1]), f"https://github.com/{repo}.git")
                for repo in CONSUMER_REPOSITORIES
            ]
            return check_consumers(*github_release_reader(BASE_REPOSITORY), consumers,
                                   output=args.prepare.resolve() if args.prepare is not None else None)
    except (KeyError, OSError, ValueError, subprocess.CalledProcessError) as error:
        print(f"ERROR {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
