"""Resolve a stable Sioux Falls release and stage its gitlink in a consumer checkout."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
from tempfile import TemporaryDirectory

TAG = re.compile(r"v([0-9]{4})\.(0|[1-9][0-9]*)")
GIT_SHA = re.compile(r"[0-9a-f]{40}")
GITLINK = "scenarios/siouxfalls-2026"
PLAN_ASSET = "siouxfalls-2026-equilibrium-plans.xml.gz"
SUMS_ASSET = "SHA256SUMS"
PLAN_CHECKSUM = re.compile(rf"([0-9a-fA-F]{{64}}) [ *]{re.escape(PLAN_ASSET)}")


def select_release(releases, requested_tag=None):
    if requested_tag is not None and not TAG.fullmatch(requested_tag):
        raise ValueError(f"Invalid release tag: {requested_tag!r}")

    stable = {
        release["tag_name"]: release
        for release in releases
        if TAG.fullmatch(release["tag_name"])
        and release["draft"] is False
        and release["prerelease"] is False
        and release["published_at"]
    }
    if requested_tag is not None and requested_tag not in stable:
        raise ValueError(f"{requested_tag} is not a published stable release")
    if not stable:
        raise ValueError("No published stable release")
    newest = max(stable, key=lambda tag: tuple(map(int, TAG.fullmatch(tag).groups())))
    if requested_tag is not None and requested_tag != newest:
        raise ValueError(f"{requested_tag} was superseded by {newest}")
    return stable[newest]


def resolve_tag(tag, api):
    ref = api(f"git/ref/tags/{tag}")
    if ref["ref"] != f"refs/tags/{tag}":
        raise ValueError(f"Unexpected Git ref for {tag}: {ref['ref']}")
    target = ref["object"]
    seen = set()
    while target["type"] == "tag":
        sha = target["sha"]
        if not GIT_SHA.fullmatch(sha) or sha in seen:
            raise ValueError(f"Invalid annotated tag chain for {tag}")
        seen.add(sha)
        target = api(f"git/tags/{sha}")["object"]
    if target["type"] != "commit" or not GIT_SHA.fullmatch(target["sha"]):
        raise ValueError(f"{tag} does not resolve to a commit")
    return target["sha"]


def uploaded_asset(release, name):
    matches = [asset for asset in release["assets"] if asset["name"] == name]
    if len(matches) != 1 or matches[0]["state"] != "uploaded":
        raise ValueError(f"{release['tag_name']} must have exactly one uploaded asset named {name}")
    return matches[0]


def verify_assets(release, download, *, metadata_only=False):
    sums_asset = uploaded_asset(release, SUMS_ASSET)
    plans_asset = uploaded_asset(release, PLAN_ASSET)
    with TemporaryDirectory() as directory:
        sums = Path(directory, SUMS_ASSET)
        download(f"releases/assets/{sums_asset['id']}", sums)
        entries = []
        for line in sums.read_text(encoding="utf-8").splitlines():
            fields = line.split(maxsplit=1)
            if len(fields) == 2 and fields[1].removeprefix("*") == PLAN_ASSET:
                entries.append(line)
        match = PLAN_CHECKSUM.fullmatch(entries[0]) if len(entries) == 1 else None
        if not match:
            raise ValueError(f"{SUMS_ASSET} must contain exactly one valid SHA-256 for {PLAN_ASSET}")
        expected = match[1].lower()

        if metadata_only:
            if plans_asset.get("digest") != f"sha256:{expected}":
                raise ValueError(f"GitHub SHA-256 for {PLAN_ASSET} is missing or disagrees with {SUMS_ASSET}")
            return expected

        plans = Path(directory, PLAN_ASSET)
        download(f"releases/assets/{plans_asset['id']}", plans)
        with plans.open("rb") as stream:
            actual = hashlib.file_digest(stream, "sha256").hexdigest()
        if actual != expected:
            raise ValueError(f"SHA-256 mismatch for {PLAN_ASSET}: expected {expected}, got {actual}")
        return actual


def find_release(api, requested_tag=None):
    pages = api("releases?per_page=100", paginate=True)
    return select_release((release for page in pages for release in page), requested_tag)


def release_revision(release, api, download, *, metadata_only=False):
    return {
        "tag": release["tag_name"],
        "commit": resolve_tag(release["tag_name"], api),
        "asset_sha256": verify_assets(release, download, metadata_only=metadata_only),
        "release_url": release["html_url"],
    }


def resolve_revision(requested_tag, api, download):
    return release_revision(find_release(api, requested_tag), api, download)


def prepare_consumer(checkout, repository, revision):
    def git(*args):
        return subprocess.check_output(["git", "-C", str(checkout), *args], text=True).strip()

    target = revision["commit"]
    if not GIT_SHA.fullmatch(target):
        raise ValueError("The base revision must contain a full Git commit SHA")
    if git("diff", "--cached", "--name-only"):
        raise ValueError("The consumer index is not clean")
    base = git("rev-parse", "HEAD")
    entry = git("ls-tree", base, "--", GITLINK)
    if not entry.startswith("160000 commit "):
        raise ValueError(f"The consumer must have an existing gitlink at {GITLINK}")
    previous = entry.split()[2]
    url = git("config", "--blob", f"{base}:.gitmodules", "--get", f"submodule.{GITLINK}.url")
    if url != f"https://github.com/{repository}.git":
        raise ValueError(f"{GITLINK} refers to an unexpected repository: {url}")

    if previous != target:
        git("update-index", "--cacheinfo", f"160000,{target},{GITLINK}")
    return {
        "base_commit": base,
        "previous_commit": previous,
        "changed": previous != target,
        "revision": revision,
    }


def github_release_reader(repository, *, token=None):
    env = {**os.environ, "GH_TOKEN": token} if token else None

    def api(endpoint, *, paginate=False):
        pagination = ["--paginate", "--slurp"] if paginate else []
        return json.loads(subprocess.check_output(
            ["gh", "api", *pagination, f"repos/{repository}/{endpoint}"], env=env
        ))

    def download(endpoint, destination):
        with destination.open("wb") as stream:
            subprocess.run(
                ["gh", "api", "-H", "Accept: application/octet-stream", f"repos/{repository}/{endpoint}"],
                env=env,
                stdout=stream,
                check=True,
            )

    return api, download


def resolve_from_github(repository, tag, *, token=None):
    return resolve_revision(tag, *github_release_reader(repository, token=token))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    resolve = commands.add_parser("resolve")
    resolve.add_argument("--repository", required=True)
    resolve.add_argument("--tag", required=True)
    prepare = commands.add_parser("prepare")
    prepare.add_argument("--repository", required=True)
    prepare.add_argument("--checkout", type=Path, required=True)
    prepare.add_argument("--revision", required=True)
    args = parser.parse_args()

    try:
        if args.command == "resolve":
            revision = resolve_from_github(args.repository, args.tag)
            print(json.dumps(revision))
            if output := os.environ.get("GITHUB_OUTPUT"):
                with open(output, "a", encoding="utf-8") as stream:
                    print(f"revision={json.dumps(revision)}", file=stream)
        else:
            print(json.dumps(prepare_consumer(args.checkout, args.repository, json.loads(args.revision))))
    except (ValueError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
