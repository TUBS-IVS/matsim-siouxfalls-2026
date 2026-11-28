"""Coordinate the two consumer PRs and separately confirm the observed release pair."""

import argparse
from dataclasses import dataclass
import json
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import time
from urllib.parse import urlencode

from update_consumers import GIT_SHA, GITLINK, resolve_from_github


class Consumer:
    """Inspect remote branch tips and construct gitlink-only commits without a checkout."""

    def __init__(self, repository, branch, jobs, directory, remote):
        self.repository = repository
        self.branch = branch
        self.jobs = jobs
        self.directory = directory
        directory.mkdir()
        self.git("init", "--bare", "-q")
        self.git("remote", "add", "origin", remote)

    def git(self, *args):
        return subprocess.check_output(["git", "-C", self.directory, *args], encoding="utf-8")

    def tip(self, branch):
        entry = self.git("ls-remote", "--heads", "origin", f"refs/heads/{branch}").strip()
        if not entry:
            return None
        sha, ref = entry.split()
        if not GIT_SHA.fullmatch(sha) or ref != f"refs/heads/{branch}":
            raise ValueError(f"Unexpected remote branch: {entry}")
        return sha

    def fetch(self, sha):
        if not sha or not GIT_SHA.fullmatch(sha):
            raise ValueError(f"Missing or invalid commit for {self.repository}: {sha}")
        self.git("fetch", "--quiet", "--no-tags", "--depth=2", "--filter=blob:none", "origin", sha)

    def gitlink(self, sha, base_repo):
        entry = self.git("ls-tree", sha, "--", GITLINK).strip().split()
        if len(entry) != 4 or entry[:2] != ["160000", "commit"] or entry[3] != GITLINK:
            raise ValueError(f"{self.repository}@{sha} lacks the base gitlink")
        config = ["config", "--blob", f"{sha}:.gitmodules", "--get"]
        url = self.git(*config, f"submodule.{GITLINK}.url").strip()
        path = self.git(*config, f"submodule.{GITLINK}.path").strip()
        if url != f"https://github.com/{base_repo}.git" or path != GITLINK:
            raise ValueError(f"{self.repository}@{sha} has an unexpected submodule configuration")
        return entry[2]

    def stage(self, base, commit):
        self.git("read-tree", base)
        self.git("update-index", "--cacheinfo", f"160000,{commit},{GITLINK}")
        return self.git("write-tree").strip()

    def proposal(self, artifacts, base_repo, revision):
        directory = artifacts / ("base-update-" + self.repository.split("/")[1])
        data = json.loads((directory / "target.json").read_text(encoding="utf-8"))
        base = data["base_commit"]
        self.fetch(base)
        previous = self.gitlink(base, base_repo)
        if (data["revision"] != revision or data["previous_commit"] != previous
                or data["changed"] is not (previous != revision["commit"])):
            raise ValueError(f"Invalid target.json for {self.repository}")
        tree = self.stage(base, revision["commit"])
        patch = self.git("diff", "--cached", "--no-ext-diff", "--submodule=short", "--full-index", base)
        if (directory / "gitlink.patch").read_bytes() != patch.encode():
            raise ValueError(f"Invalid gitlink.patch for {self.repository}")
        return base, previous, tree


class GitHub:
    def api(self, repository, endpoint, *, method="GET", data=None, pages=False, base=False):
        token = os.environ["BASE_TOKEN" if base else "GH_TOKEN"]
        args = ["gh", "api", "--method", method, f"repos/{repository}" + (f"/{endpoint}" if endpoint else "")]
        if pages:
            args += ["--paginate", "--slurp"]
        if data is not None:
            args += ["--input", "-"]
        return json.loads(subprocess.check_output(
            args, input=json.dumps(data) if data is not None else None, encoding="utf-8",
            env={**os.environ, "GH_TOKEN": token},
        ))

    def current(self, repository, revision):
        return resolve_from_github(repository, revision["tag"], token=os.environ["BASE_TOKEN"])

    def check_merge_policy(self, consumer):
        repository = self.api(consumer.repository, "")
        if repository["default_branch"] != consumer.branch:
            raise ValueError(f"{consumer.repository}: unexpected default branch")
        if not repository["allow_auto_merge"] or not repository["allow_merge_commit"]:
            raise ValueError(f"{consumer.repository}: auto-merge and merge commits must both be allowed")
        branch = self.api(consumer.repository, f"branches/{consumer.branch}")
        if not branch["protected"]:
            raise ValueError(f"{consumer.repository}/{consumer.branch}: branch protection is required")

    def checks(self, candidate):
        consumer = candidate.consumer
        sha = candidate.head
        event = "pull_request" if candidate.pull else "push"
        query = urlencode({"head_sha": sha, "branch": candidate.branch, "event": event, "per_page": 1})
        runs = self.api(consumer.repository, f"actions/workflows/ci.yml/runs?{query}")["workflow_runs"]
        if not runs:
            return False
        run = runs[0]
        if (run["head_sha"] != sha or run["head_branch"] != candidate.branch or run["event"] != event
                or run["head_repository"]["full_name"] != consumer.repository):
            raise ValueError(f"CI run does not match {consumer.repository}@{sha}")
        if candidate.pull and not any(
                pr["number"] == candidate.pull and pr["head"]["sha"] == sha
                and pr["base"]["ref"] == consumer.branch and pr["base"]["sha"] == candidate.base
                for pr in run["pull_requests"]):
            raise ValueError(f"CI run is not for the current PR and target branch: {run['html_url']}")
        if run["status"] != "completed":
            return False
        if run["conclusion"] != "success":
            raise ValueError(f"{consumer.repository}@{sha} CI: {run['conclusion']} ({run['html_url']})")
        attempt = f"actions/runs/{run['id']}/attempts/{run['run_attempt']}"
        pages = self.api(consumer.repository, f"{attempt}/jobs?per_page=100", pages=True)
        jobs = [job for page in pages for job in page["jobs"]]
        for name in sorted(consumer.jobs):
            matches = [job for job in jobs if job["name"] == name]
            if not matches:
                return False
            if (len(matches) != 1 or matches[0]["head_sha"] != sha
                    or matches[0]["status"] != "completed" or matches[0]["conclusion"] != "success"):
                raise ValueError(f"{consumer.repository}@{sha}: missing or unsuccessful CI job {name!r}")
        return True


@dataclass
class Candidate:
    consumer: Consumer
    base: str
    head: str
    branch: str
    pull: int | None
    verified_merge: bool = False


def check_release(api, base_repo, revision):
    if api.current(base_repo, revision) != revision:
        raise ValueError(f"Stable release changed since resolution: {revision['tag']}")


def ensure_pull(api, consumer, proposal, base_repo, revision):
    base, previous, tree = proposal
    target = revision["commit"]
    tip = consumer.tip(consumer.branch)
    consumer.fetch(tip)
    if consumer.gitlink(tip, base_repo) == target:
        return Candidate(consumer, tip, tip, consumer.branch, None)
    if tip != base:
        raise ValueError(f"{consumer.repository}/{consumer.branch} moved; prepare fresh proposals")
    branch = f"base-update/{revision['tag']}"
    repo = consumer.repository
    query = urlencode({"head": repo.split("/")[0] + ":" + branch, "base": consumer.branch, "state": "all"})
    pulls = api.api(repo, "pulls?" + query)
    if len(pulls) > 1 or (pulls and pulls[0]["state"] != "open"):
        raise ValueError(f"Review the existing PR history for {repo}/{branch}")
    if pulls and pulls[0].get("auto_merge") is not None:
        raise ValueError(f"Disable separately armed auto-merge for {repo}/{branch}")
    head = consumer.tip(branch)
    parents = []
    if head:
        consumer.fetch(head)
        # Only a previous single-purpose update may be refreshed after its target branch advances.
        parents = consumer.git("show", "-s", "--format=%P", head).split()
        head_tree = consumer.git("rev-parse", head + "^{tree}").strip()
        if len(parents) != 1 or consumer.stage(parents[0], target) != head_tree:
            raise ValueError(f"Unexpected update branch contents at {repo}@{head}")
    if parents != [base]:
        new_head = consumer.git("-c", "user.name=Sioux Falls release workflow",
                                "-c", "user.email=release@users.noreply.github.com",
                                "commit-tree", tree, "-p", base, "-m", f"Use Sioux Falls {revision['tag']}").strip()
        ref = f"refs/heads/{branch}"
        consumer.git("push", f"--force-with-lease={ref}:{head or ''}", "origin", f"{new_head}:{ref}")
        head = new_head
    title = f"Use Sioux Falls {revision['tag']}"
    body = f"Update `{GITLINK}` from `{previous}` to `{target}`.\n\n{revision['release_url']}"
    if pulls:
        pull = pulls[0]
        if pull["body"] != body or pull["title"] != title:
            api.api(repo, f"pulls/{pull['number']}", method="PATCH", data={"title": title, "body": body})
    else:
        pull = api.api(repo, "pulls", method="POST",
                       data={"base": consumer.branch, "head": branch, "title": title, "body": body})
    return Candidate(consumer, base, head, branch, pull["number"])


def check_candidate(api, candidate, *, merge):
    consumer = candidate.consumer
    if consumer.tip(consumer.branch) != candidate.base:
        raise ValueError(f"{consumer.repository}/{consumer.branch} moved; rerun with fresh proposals")
    if candidate.verified_merge:
        return True
    if candidate.pull:
        pr = api.api(consumer.repository, f"pulls/{candidate.pull}")
        if (pr["state"] != "open" or pr["draft"] or pr["head"]["sha"] != candidate.head
                or pr["head"]["ref"] != candidate.branch or pr["base"]["ref"] != consumer.branch
                or pr["base"]["sha"] != candidate.base
                or any(pr[side]["repo"]["full_name"] != consumer.repository for side in ("head", "base"))
                or consumer.tip(candidate.branch) != candidate.head):
            raise ValueError(f"PR {consumer.repository}#{candidate.pull} changed since preparation")
        if pr.get("auto_merge") is not None:
            raise ValueError(f"Disable separately armed auto-merge for {consumer.repository}#{candidate.pull}")
        return api.checks(candidate) and (
            not merge or (pr["mergeable"] is True and pr["mergeable_state"] == "clean")
        )
    return api.checks(candidate)


def coordinate(api, consumers, artifacts, base_repo, revision, *, merge, wait=time.sleep):
    check_release(api, base_repo, revision)
    if merge:
        for consumer in consumers:
            api.check_merge_policy(consumer)
    proposals = [c.proposal(artifacts, base_repo, revision) for c in consumers]
    candidates = [ensure_pull(api, c, p, base_repo, revision) for c, p in zip(consumers, proposals)]
    deadline = time.monotonic() + 45 * 60
    while True:
        ready = [check_candidate(api, candidate, merge=merge) for candidate in candidates]
        if all(ready):
            check_release(api, base_repo, revision)
            # Release verification downloads the asset; sample the PRs again afterwards.
            ready = [check_candidate(api, candidate, merge=merge) for candidate in candidates]
        if not all(ready):
            if time.monotonic() >= deadline:
                raise ValueError("Timed out waiting for both consumers to be ready")
            wait(30)
            continue
        if not merge:
            return None
        pending = next((c for c in candidates if c.pull), None)
        if pending is None:
            return {c.consumer.repository: c.head for c in candidates}
        consumer = pending.consumer
        result = api.api(consumer.repository, f"pulls/{pending.pull}/merge", method="PUT",
                         data={"sha": pending.head, "merge_method": "merge"})
        if not result["merged"]:
            raise ValueError(f"Merge refused for {consumer.repository}: {result['message']}")
        landed = consumer.tip(consumer.branch)
        consumer.fetch(landed)
        if landed != result["sha"] or consumer.gitlink(landed, base_repo) != revision["commit"]:
            raise ValueError(f"Unconfirmed merge on {consumer.repository}/{consumer.branch}")
        if consumer.git("rev-parse", landed + "^{tree}") != consumer.git("rev-parse", pending.head + "^{tree}"):
            raise ValueError(f"Merge tree differs from tested PR head on {consumer.repository}")
        candidates[candidates.index(pending)] = Candidate(
            consumer, landed, landed, consumer.branch, None, verified_merge=True)


BEGIN = "<!-- siouxfalls-consumer-pair:begin -->"
END = "<!-- siouxfalls-consumer-pair:end -->"


def confirm(api, consumers, base_repo, revision, pair):
    check_release(api, base_repo, revision)
    if set(pair) != {c.repository for c in consumers}:
        raise ValueError("Incomplete consumer pair")
    lines = [BEGIN, "### Confirmed consumer revisions", "",
             f"Base {revision['tag']} at `{revision['commit']}`",
             f"Equilibrium plans SHA-256: `{revision['asset_sha256']}`", ""]
    for consumer in consumers:
        tip = consumer.tip(consumer.branch)
        consumer.fetch(tip)
        if tip != pair[consumer.repository] or consumer.gitlink(tip, base_repo) != revision["commit"]:
            raise ValueError(f"Unconfirmed gitlink on {consumer.repository}/{consumer.branch}")
        lines.append(f"- {consumer.repository} (`{consumer.branch}`): `{tip}`")
    block = "\n".join([*lines, END])
    release = api.api(base_repo, f"releases/tags/{revision['tag']}", base=True)
    body = release["body"] or ""
    if BEGIN in body or END in body:
        if body.count(BEGIN) != 1 or body.count(END) != 1 or body.index(BEGIN) >= body.index(END):
            raise ValueError("Malformed confirmation markers in release description")
        updated = body[:body.index(BEGIN)] + block + body[body.index(END) + len(END):]
    else:
        updated = body + ("\n\n" if body else "") + block
    if updated != body:
        api.api(base_repo, f"releases/{release['id']}", method="PATCH", data={"body": updated}, base=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    coordination = commands.add_parser("coordinate")
    coordination.add_argument("--artifacts", type=Path, required=True)
    coordination.add_argument("--mode", choices=("review", "merge"), required=True, type=str.lower)
    commands.add_parser("confirm")
    args = parser.parse_args()
    base_repo = os.environ["GITHUB_REPOSITORY"]
    revision = json.loads(os.environ["REVISION"])
    api = GitHub()
    with TemporaryDirectory() as directory:
        consumers = []
        for name, branch, jobs in [
            ("matsim-siouxfalls-ptopt", "master", ("PT-Opt build and tests", "PT-Opt feeder evaluation")),
            ("matsim-siouxfalls-cablecar", "main", ("build", "siouxfalls-smoke")),
        ]:
            repo = f"TUBS-IVS/{name}"
            consumers.append(Consumer(
                repo, branch, jobs, Path(directory, name), f"https://github.com/{repo}.git"))
        if args.command == "coordinate":
            pair = coordinate(api, consumers, args.artifacts, base_repo, revision, merge=args.mode == "merge")
            if pair is None:
                print("Both consumer CIs passed. Update pull requests remain available for review.")
            else:
                with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
                    print(f"pair={json.dumps(pair)}", file=output)
        else:
            confirm(api, consumers, base_repo, revision, json.loads(os.environ["PAIR"]))


if __name__ == "__main__":
    main()
