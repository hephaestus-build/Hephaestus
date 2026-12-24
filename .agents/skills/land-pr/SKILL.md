---
name: land-pr
description: |
  Regenerate, test, format, branch, commit, push, and open the PR.
disable-model-invocation: true
allowed-tools:
  - Bash(gh *)
  - Bash(git *)
  - Bash(vp *)
  - Bash(./gradlew *)
  - Read
  - Write
  - Grep
  - Glob
metadata:
  source: internal
  version: "2.0.0"
---

# Land PR

## 1. See what changed

```bash
git fetch origin main
git status --short
git diff origin/main...HEAD --stat
```

No uncommitted change and no commit ahead of `origin/main` means nothing to land.

## 2. Know which CI legs your diff triggers

`detect-changes` in `.github/workflows/cicd.yml` holds the path filters.
Read it instead of guessing.
Two path groups need attention:

- `docs/**`, `scripts/**`, and the root lint, format, and tsconfig files select the `Tooling and docs` leg.
  Some shared inputs also select server checks. Read each filter that matches the diff.
- `package.json` or `pnpm-lock.yaml` select every source quality leg.

A PR outside the [light tier](../../../docs/contributor/ci-cd.mdx#light-tier-for-stacked-layers) uses the fast tier.
For PRs and merge groups, `server` or `test-config` must match to select server suites.
A selected PR outside the light tier runs `review`. Its merge group runs the numbered integration shards and the database tests.
A fork PR, a release candidate and `ci:full` run them on the PR too.
A draft runs the [draft tier](../../../docs/contributor/ci-cd.mdx#draft-tier) until it is marked ready, or until it carries `ci:full`.

The PR's own CI and its merge group are the server check: do not validate the server suites again on another machine before you queue.
For a risky server change, add `ci:full` to run the shards on the PR.
Drills and browser suites have their own path conditions.
On PRs outside the light tier and the draft tier, a migration change also selects the database tests and the drills.
A change to a Spring Data repository selects the database tests there.

To reproduce a queue-tier failure, add the `ci:full` label, then push or re-run all jobs.
It enables the queue tier but keeps path selection
([Two verification tiers](../../../docs/contributor/ci-cd.mdx#two-verification-tiers)).

Reconcile changed dependency inputs before you run a local command.
See [Dependency installation](../../../docs/contributor/local-verification.mdx#dependency-installation)
for the native install procedure.

## 3. Regenerate what your change invalidated

Generated artifacts are never hand-edited, and regeneration is destructive — it empties the target
directory first, so stash local edits.

```bash
vp run generate:api          # controllers or DTOs changed: rewrites openapi.yaml, agent-gateway.yaml AND the generated clients
vp run db:draft-changelog    # entities changed (needs Docker); writes and wires the changelog, then prune it
vp run db:generate-erd-docs  # after pruning a changelog
```

`generate:api:specs` packages the server and boots the executable JAR on ports
it allocates itself.
Thus, no ports need to be freed.
Root `AGENTS.md` § Command caveats covers the `HEPHAESTUS_APPLICATION_JAR` shortcut for a JAR you already built.

## 4. Changeset

A change to shipped code needs a `.changeset/*.md`, or `verify-changesets` fails it.
Shipped code is `server/`, `webapp/`, `docker/` and `extension/`, without their tests, stories, and docs.

```bash
vp exec changeset          # user-facing: pick the bump, write the summary in the operator's voice
vp exec changeset --empty  # no user-facing effect; say why in the body
```

`vp exec changeset` is interactive.
With no TTY, hand-write `.changeset/<slug>.md`.
`.changeset/README.md` owns the voice, the version bump, and the rules for a breaking change.
Never change `MIGRATION.md`.

Changing `db/changelog/` without changing `.changeset/` is always wrong.

## 5. Check what you wrote

Read the whole diff against the goal of the task.
Remove what the goal does not need.
Then do root `AGENTS.md` § Before review on the diff, the docs, and the changeset.

Give the fresh agent the goal, read-only access, and no opinion of your own.
Its diff is `git diff $(git merge-base origin/main HEAD)`, which also has your uncommitted work. Name each untracked file.
Check each finding against the code, and fix what is true before you push.

## 6. Run the tests your diff can break

Run the test files that cover the change, on the final code.
Skip what already passed on this code (root `AGENTS.md` § Verifying).

```bash
vp -C webapp test --run --project app <files>                      # webapp
(cd server && ./gradlew :application:test --tests '<ClassName>')   # server unit; server/AGENTS.md § Test tiers has the others
vp run docs:build                                                  # documentation
```

The push in step 8 compiles nothing and runs no test. CI does both, on the PR and in the merge group.
Do not run a complete tier here. Run the classes that cover the change.
After a change to a module boundary, run the affected architecture test class too.

## 7. Format

```bash
vp run format
```

Regeneration writes unformatted output, so format comes after it.
Run `vp run check` too only when the diff changes a shared input, such as the lockfile.

## 8. Branch, commit, push

```bash
git status --short
git fetch origin main
git diff origin/main...HEAD --stat    # committed work, against the merge base
git diff --stat                      # uncommitted work
```

Stage only the paths of this task.
Changes in the worktree that you did not make belong to the maintainer, so never use `git add -A`.
If no change of this task is uncommitted, do the steps below without `git add` and `git commit`.
The hook skips a push to a remote that hides `github.com` behind an SSH alias.
For such a remote, run `vp run check:push` after the commit and before the push.

```bash
git branch --show-current    # if main, branch first
git switch -c <type>/<description>
git add <path>...
git commit -m "<type>(<scope>): <description>"
git push -u origin HEAD
```

Types and scopes are enumerated in `commitlint.config.ts`, which is what validates the PR title —
read it there instead of in a copy.
Do not put `!` in the title.
The changeset, not the header, carries breaking changes.

## 9. Open the PR

```bash
PAGER=cat gh pr view --json number,url
```

If that reports that the current branch has no pull request, write the body in `tmp/pr-body.md`. Git ignores `tmp/`.
Use the sections of `.github/PULL_REQUEST_TEMPLATE.md` and delete the ones that do not apply.

The title says what changes for the reader, not which mechanism changed.
The squash merge makes it the commit message.

```text
Bad:  fix(webapp): add useDeferredValue to FeedbackList
Good: fix(webapp): feedback list no longer jumps while it loads
```

The body starts with the problem in one or two sentences, in the words of the person who has it.
Then it explains the fix and how you verified it.
Do not start with a list of changed files.

```text
Bad:  Moved the filter state into a search param, added useSearchState, updated three stories.
Good: Reloading the practice list reset its filters, so a shared link showed a different list.
      The filters are now part of the URL.
```

Before you create the PR, check the title and the body for secrets, tokens, and private details.
For each sentence in the body, find the line or the test that makes it true.
Add no harness or tool marker, such as a "Generated with" line or a session link: `Validate PR` fails a body that has one.
A `Co-authored-by:` trailer that names a model is allowed.
Open it ready for review. A draft is for unfinished work.

```bash
PAGER=cat gh pr create --base main --title "<type>(<scope>): <description>" --body-file tmp/pr-body.md
```

If GraphQL is rate-limited, `gh pr create` fails. The REST limit is separate:

```bash
PAGER=cat gh api repos/{owner}/{repo}/pulls -f base=main -f head="$(git branch --show-current)" \
  -f title="<type>(<scope>): <description>" -F body=@tmp/pr-body.md --jq .html_url
```

## 10. Upload visual evidence

For a UI change, save PR-only evidence under the ignored `tmp/` directory and inspect it for
secrets, personal data, and unrelated content. Give each image alt text that describes the visible
state. For a video, describe the behavior that the video shows in the PR body.

```bash
mkdir -p tmp
gh pr edit --attach './tmp/before.png#Settings before the change' --attach './tmp/after.png#Settings after the change'
```

An upload can add earlier files before a later file fails. Inspect the PR before retrying, then
attach only the missing files.

Request the [visual review](../../../docs/contributor/ci-cd.mdx#visual-review) when the diff changes one of these:

- the theme or a design token: `webapp/src/styles.css` or `webapp/src/styles/`
- a component that many pages share, such as one in `webapp/src/components/ui/`

```bash
gh pr edit --add-label visual-review
```

Add the label once, on the head that you want reviewed. For a later head, remove the label and add it again.
Do not add it to other PRs unless a reviewer asks for it: the review builds two Storybooks, and no gate waits for it.

## 11. Verify

```bash
PAGER=cat gh pr view --json url,title -q '"PR: \(.title)\nURL: \(.url)"'
```

Open the URL and check that every attachment renders, describes the intended state, and contains no
sensitive or unrelated content.

## 12. Hand off

Hand off to `/watch-pr`, which watches the PR until it is ready to merge.
