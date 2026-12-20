# ADR 0174: A change fails on the advisories it introduces, and a release fails on every advisory

**Status:** Accepted
**Date:** 2026-12-01
**Authors:** Felix T.J. Dietrich

**Amends:** [ADR 0092](0092-ci-builds-each-image-once-a-release-signs-one-lock-and-hosts-pull-it.md), decision 3
**Amended by:** [ADR 0190](0190-a-change-is-judged-against-the-advisory-snapshot-that-it-pins-and-a-release-against-the-newest-advisories.md)

## Context

The dependency vulnerability gate scans every lockfile of the checkout on every pull request and merge group.
A `main` push builds and scans each image that its merge group did not publish.
Thus, an advisory that is published against a package on `main` fails every open pull request, the merge queue, `main` and the release at the same time.
The change under test did not cause the finding, and it cannot remove it.
The only valve is an exception.
An exception records an accepted risk, but here it unblocks unrelated work.

The real constraint: a known, fixable vulnerability must not ship in a release, and it must not stay on `main` without an owner.

## Decision drivers

- A failed check on a change must mean that the change is wrong.
- The vulnerability policy is evaluated at build and release time (AGENTS.md, non-negotiable 3).
- The fix for an advisory must merge at once, also when a second advisory appears.
- An exception keeps one meaning: an accepted risk, for at most 90 days.

## Considered options

1. **The whole tree fails on every event.** One advisory stops all merges. Each new advisory needs an approved exception before unrelated work can merge.
2. **Report-only on pull requests and merge groups, strict at release.** Nothing makes a fix urgent while releases are rare. A pull request can add a vulnerable package without a failed check.
3. **A change fails on what it introduces, a bound limits how long a base finding passes, and the release is strict (chosen).** It costs a second Trivy pass over the base, about 30 to 60 seconds in the Security job.
4. **Option 3, with the bound counted from the first time `main` had the finding.** This needs a stored first-seen date for each finding. The advisory's publication date gives the same pressure without stored state.

## Decision

1. **A pull request and a merge group fail on a dependency finding that they introduce.** The finding is fixable and HIGH or CRITICAL, and no exception covers it. It is introduced when its key (advisory, package, lockfile) is in the head and not in the base. The base is the event base: the pull request's base, or the commit where a merge group leaves `main`. The key has no version, so a change that moves an affected package to another affected version introduces nothing.
2. **A finding that the base already has is reported until its advisory is 7 days old.** The job summary and a warning name it. After 7 days, it fails every change until a fix or an exception lands. An advisory without a publication date counts as older than 7 days.
3. **A `main` push reports an image policy refusal and does not fail.** The merge group judged the change, so a refusal on a push is a finding that the base already had, or a scan that did not complete. Staging keeps following `main`, and the release scans every image again.
4. **The Version PR, the version-bump push that the release is cut from, a manual run and the release evidence gate fail on every fixable HIGH or CRITICAL finding.** The dependency gate judges the whole tree there, and the release evidence gate every image. This does not change.
5. **Exceptions do not change.** `security/trivy-dependency-ignore.yaml` and `security/vulnerability-policy.json` keep a statement and at most 90 days for each entry. Both scans read the head's exceptions.

## Consequences

- Good: an advisory on `main` no longer stops unrelated changes, and its fix merges at once.
- Good: an exception again means an accepted risk.
- Good: a release still cannot ship a known, fixable HIGH or CRITICAL finding.
- Bad: for up to 7 days, `main` and staging can carry a known finding without an exception. Each change reports it as a warning, the daily rescan reports it in code scanning, and the Version PR refuses it.
- Bad: one more Trivy pass in each Security job.
- Bad: an advisory that is older than 7 days, whose fix appears today, fails every change at once, as before.
- Bad: an image that a pull request or a merge group rebuilds is still judged whole. A new advisory in a package that the change did not touch still fails it.

## Confirmation

- `scripts/check-dependency-findings.test.ts` covers introduced, already present, moved version, fixed, the bound, and a missing publication date.
- `scripts/ci-contract-release.test.ts` checks that the Security job scans the head and the event base with the same filter and the head's exceptions, and that the Version PR, a version-bump push and a manual run pass `whole-tree`.
- `scripts/ci-contract-release.test.ts` checks that only a push reports an image refusal instead of failing.

## Revisit trigger

- A base finding fails changes for more than a day after its bound, twice in one quarter.
- A new advisory in an image that a merge group rebuilds blocks the queue.
- Releases come less often than one candidate a week.

## Sources

- [About dependency review](https://docs.github.com/en/code-security/supply-chain-security/understanding-your-software-supply-chain/about-dependency-review): GitHub judges a pull request by the diff of dependency changes between its base and head commits, and leaves the vulnerabilities already in the dependencies to Dependabot alerts. Decision 1 applies the same split to the verdict.
- [Trivy reporting](https://trivy.dev/latest/docs/configuration/reporting/): the JSON report gives each vulnerability its publication date, which decision 2 reads.

## Update — 2026-12-18: a change reads a pinned advisory snapshot

The revisit trigger "A new advisory in an image that a merge group rebuilds blocks the queue" fired.
[ADR 0190](0190-a-change-is-judged-against-the-advisory-snapshot-that-it-pins-and-a-release-against-the-newest-advisories.md) makes a pull request and a merge group read the advisory snapshot that the commit pins.
The last consequence above now applies only to the bump pull request of that snapshot.
The 7-day bound of decision 2 counts for a change only when its snapshot knows the advisory.
Decision 4 does not change: the Version PR and the release read the newest database.
