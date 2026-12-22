---
name: fix-ci
description: |
  Read every failing check in one pass, fix in dependency order, push once.
  Use when CI is failing, tests are broken, GitHub Actions report errors, or PR checks show red.
allowed-tools:
  - Bash(gh *)
  - Bash(git *)
  - Bash(vp *)
  - Bash(./gradlew *)
  - Read
  - Grep
  - Glob
metadata:
  source: internal
  version: "2.0.0"
---

# Fix CI

Diagnose every failing check in one pass.
Then push once.

The queue tier holds the numbered integration shards, the database tests, the drills and the browser suites.
A queue-tier failure first shows as a removal from the merge queue, with a comment that links the failed run.
Read that run like a pull-request run.
A same-repository PR leaves the numbered shards to its merge group.
It also leaves the database tests there, unless it changes a Spring Data repository or a migration.
To reproduce a queue-tier failure on the pull request, add the `ci:full` label, then push or re-run **all** jobs
([Two verification tiers](../../../docs/contributor/ci-cd.mdx#two-verification-tiers)).

An image build or scan failure also first shows there.
A pull request builds images only for the `ci:images` label, Kubernetes jobs or release evidence.
To reproduce it on the pull request, add the `ci:images` label, then push or re-run all jobs.
A label starts no run, and a re-run of only the failed jobs does not see it.
If you fix only 2 of 5 failures, you waste a push cycle and a full CI run.

## 1. Wait for the run to finish

```bash
PAGER=cat gh pr view --json number,statusCheckRollup --jq '{
  pr: .number,
  failed: [.statusCheckRollup[] | select(.conclusion == "FAILURE") | {name, url: .detailsUrl}],
  pending: [.statusCheckRollup[] | select(.status == "IN_PROGRESS" or .status == "QUEUED") | .name]
}'
```

Anything pending means you do not yet know the failure set.

## 2. Read the job summaries before the logs

The `Quality` legs and the `Build / Generated API` job write a table to
`$GITHUB_STEP_SUMMARY` naming the fixing command per failed check, and emit the same text as
`::error::` annotations. That table is the prescription. Logs are for what it cannot express — a
test assertion, a type error.

For a removal from the merge queue, take the run ID from the comment instead.

```bash
RUN_ID=$(PAGER=cat gh run list --workflow cicd.yml --event pull_request --commit "$(git rev-parse HEAD)" --limit 1 \
  --json databaseId --jq '.[0].databaseId')    # another workflow failed? Its run ID is in the URL from step 1.
PAGER=cat gh api --paginate "repos/{owner}/{repo}/actions/runs/$RUN_ID/jobs?per_page=100" \
  --jq '.jobs[] | select(.conclusion == "failure" and (.name | test("CI Status|all-ci") | not)) | {id, name}'
```

Then per failed job id:

```bash
PAGER=cat gh api "repos/{owner}/{repo}/actions/jobs/$JOB_ID/logs" 2>&1 | tail -80
```

Read every failure before changing anything.

## 3. Fix in dependency order

Fix formatting first, then lint, then types, then behavior.
An earlier fix often removes a later failure.
Each leg's annotation names its own command.
This table adds only what the annotation cannot tell you.

| Failure | What it actually means |
|---|---|
| `routeTree.gen.ts is stale` | A Vite build writes it. `vp run build:webapp`, then commit the file. |
| `Brand assets are stale` | `Quality / Webapp stories` runs `export:assets` after `test:storybook`. Thus, the job fails after a clean pass line. Run `vp run --filter webapp export:assets`. Commit `webapp/brand`, `webapp/public`, `docs/images/readme` and `docs/public/img`. |
| `Build / Generated API` | OpenAPI out of sync → `vp run generate:api`. Schema drift → `vp run db:draft-changelog`. ERD outdated → `vp run db:generate-erd-docs`. |
| `Changelog immutability guard` (Security → `Dependencies, secrets, and policy`) | A changelog that reached `main` was edited, renamed or deleted, or the baseline include changed, or a new timestamped file sorts before existing history. Fix forward with a new changeset. Never edit the released file. |
| `Verify changesets` | The PR touches shipped code with no `.changeset/*.md`. `/land-pr` step 4 has the rules. |
| `Tooling and docs` red on a docs-only PR | Expected: `docs/**` is in the tooling path filter, where `docs:lint` and `gate:diagrams` run. |

## 4. Reproduce locally before pushing

Run the command that failed, narrowed to the failing test or file, and see it fail.
Fix the cause, run the same command again, and then run `vp run format`.
Do not run the gates that passed: the pre-push hook and CI cover them.

If the failure does not occur locally, read the log for a difference in the environment.
If the cause is outside the change, rerun the failed job once and say so in your report. Do not push a guess.

`server/AGENTS.md` § Build traps and § Test tiers have the server commands.

## 5. Commit and push once

```bash
git add <path>...    # only the paths of this fix
git commit -m "fix(<scope>): resolve ci failures"
git push
```

Then hand off to `/watch-pr`, which waits for the new run.

If the same check fails twice with the same diagnosis, re-read the log rather than retrying the fix.
