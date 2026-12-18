# ADR 0190: A change is judged against the advisory snapshot that it pins, and a release against the newest advisories

**Status:** Proposed
**Date:** 2026-12-18
**Authors:** Felix T.J. Dietrich

**Amends:** [ADR 0174](0174-a-change-fails-on-the-advisories-it-introduces-and-a-release-fails-on-every-advisory.md), the image consequence

## Context

Trivy's advisory database is a moving tag that upstream republishes every six hours.
Each pull request and each merge group downloads the newest copy.
ADR 0174 makes a dependency verdict fail only on findings that the change introduces.
An image is still judged whole, and every merge group rebuilds and scans the images.
Thus, an advisory that is published against a package in an image fails the merge group of each change, also when the change did not touch that image.
The merge queue then evicts changes that are correct, and the fix for the advisory waits in the same queue.
A verdict on a commit also changes with the time of the run, so a rerun can fail where the first run passed.

The real constraint: a known, fixable vulnerability must not ship in a release (AGENTS.md, non-negotiable 3).
It does not require that each change is judged against advisories that were published after the change was written.

## Decision drivers

- A failed check on a change must mean that the change is wrong.
- The release and the daily rescan must judge the newest advisories.
- A new advisory must reach `main` with a decision for each finding: a fix or an exception.
- The same commit must get the same verdict on a rerun.

## Considered options

1. **Every scan reads the newest database (today).** An advisory fails unrelated changes in the merge queue until a fix or an exception merges. That fix waits in the same queue.
2. **Judge only the findings that an image change introduces, as ADR 0174 does for lockfiles.** Each image job must also build or pull the base image and scan it. That doubles the largest scan in each merge group, and a base image that was never built has no report to compare.
3. **Mirror the database into our own registry and pin the copy.** This needs a scheduled job with a package-writing token and a package that we keep public. Upstream already keeps every digest pullable: a digest from 2024 still answers.
4. **Pin the upstream digest in the repository, and move the pin in its own pull request (chosen).** A pull request and a merge group read the pinned digest. The bump pull request carries the new digest and the decision for each finding that it adds.

## Decision

1. **`security/advisory-database.json` pins one digest of `ghcr.io/aquasecurity/trivy-db`.** The download action reads that digest and nothing else. The mirror publishes the same database under another digest, so a pinned read has no fallback registry.
2. **A pull request and a merge group that is not a release candidate read the pinned snapshot.** The image scans and the dependency scan of the run use it. The run's immutable copy (ADR 0092) is made from it.
3. **The Version PR, a version-bump push, a manual run, the release and the daily rescan read the newest database.** They keep the 48-hour freshness bound. The download action refuses a freshness bound together with a pinned read.
4. **A change to the pin judges everything again.** It rebuilds and scans every image, scans the pinned upstream and platform images, and runs the dependency gate on the whole tree. The bump pull request fails until it carries a fix or an exception for each finding that the new snapshot adds.
5. **Renovate proposes the bump on its weekly schedule, as its own pull request, with no release-age wait.** It proposes only a new digest of the same tag. The tag is Trivy's database schema and moves with the Trivy version.
6. **Exceptions do not change.** They keep a statement and at most 90 days for each entry.

## Consequences

- Good: an advisory that is published during the week cannot evict a correct change from the merge queue.
- Good: a rerun of a commit reads the same advisories.
- Good: each new advisory reaches `main` together with its fix or its exception, in one reviewed pull request.
- Good: a release still cannot ship a known, fixable HIGH or CRITICAL finding, and the daily rescan still reports a new finding on `main` within a day.
- Bad: a pull request can add a package that the newest database calls vulnerable, if the snapshot does not know the advisory yet. The daily rescan and the Version PR find it.
- Bad: if nobody completes a bump pull request, the snapshot gets older, and pull requests check against older advisories. The daily rescan and the release still use the newest database.
- Bad: the bump pull request is the most expensive pull request of the week: it builds and scans every image.
- Bad: the Grype database that the server image's Java runtime scan reads still moves. A new Java runtime advisory can still fail a merge group.

## Confirmation

- `scripts/download-trivy-db.test.ts` checks that a pinned read fetches exactly the committed digest, refuses another registry or a malformed digest, and refuses a freshness bound.
- `scripts/ci-image-database.test.ts` checks that a pull request and a merge group read the pinned snapshot, that a release candidate, a push and a dispatch read the newest database, and that a change to the pin rebuilds every image and judges the whole tree.
- `scripts/ci-contract-release.test.ts` checks that the release and the daily rescan never read the pinned snapshot and keep the 48-hour bound.
- `scripts/renovate-config.test.ts` checks that Renovate reads the pin file.

## Revisit trigger

- A bump pull request stays open for more than 14 days.
- The Version PR or the daily rescan finds a finding that a pull request introduced, twice in one quarter.
- A Java runtime advisory evicts a merge group.
- Upstream stops keeping old digests pullable.

## Sources

- [Trivy database configuration](https://trivy.dev/latest/docs/configuration/db/): `--db-repository` takes an OCI reference, so a digest selects one exact database. Decision 1 relies on this.
- [Renovate digest pinning](https://docs.renovatebot.com/docker/#digest-pinning): Renovate updates a pinned digest of a tag in its own pull request. Decision 5 relies on this.
- [Reproducible Builds](https://reproducible-builds.org/docs/definition/): a verdict is reproducible when the same inputs give the same output. The pin makes the advisory set an input of the commit.
