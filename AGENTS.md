# Hephaestus

UI text, server responses and messages that users read, and user docs use the product voice.
Admin and contributor docs, changesets, prompts, and repository instructions use STE.
Before you write one of these, read the [writing standard](docs/contributor/simplified-technical-english.mdx).
It does not apply to your messages to the maintainer: write those in plain, complete sentences.

Hephaestus is an open-source AI mentor for learning through real project work. First use case: software engineering.
It checks work in GitHub, GitLab, and Slack against the practices that the team values.
It says what to improve and why: on the work, on a private practice page, or in a private conversation.
It is never a performance instrument (ADR 0202 rule 3).
See the [product statement](docs/contributor/practice-feedback-language.mdx#tagline-and-lead).

## What we will not compromise on

1. **Feedback earns trust or it is not sent.** A review passes through selection, evidence capture, result admission, and delivery.
   Each stage can stop with its own recorded reason.
   Never turn a capture failure into a claim about someone's work.
   Never report withheld feedback as missing evidence.
   See `docs/contributor/practice-review-pipeline.mdx`.
2. **Workspaces cannot see each other.** Check access to the workspace and scope each query.
   `DataIsolationArchitectureTest` checks entity mappings and repository methods.
   The connection checks Hibernate/JDBC SQL text only. PostgreSQL row policies check values.
   Every workspace-owned table carries the workspace.
   Every workspace endpoint is a `@WorkspaceScopedController`.
   See `docs/contributor/workspace-context.mdx`.
3. **Self-hosters get a release they can verify.** Releases have signed images, provenance, and SBOMs.
   The vulnerability policy is evaluated at build and release time.
   From 1.0.0 on, a released migration never changes.
   See `docs/contributor/release-management.mdx` and `docs/contributor/database-migration.mdx`.
4. **The artifact tested is the artifact shipped.** CI packages the server once.
   The OpenAPI spec, browser suite, and container image all come from that JAR.
   See `docs/contributor/ci-cd.mdx` § Build once.
5. **One vocabulary.** Use the terms from [Product vocabulary](#product-vocabulary)
   for product concepts in UI, code, HTTP, docs and release notes.

## How we build

Build ambitious ideas with simple systems and software that feels obvious.
Do not preserve complexity because it already exists.
Do not add machinery because it looks architecturally impressive.
Find the real constraint.
Then choose the smallest model that makes the correct behavior unsurprising.

- Make the simplest maintainable change.
  Add no abstraction, configuration, or future-proofing that the current task does not need.
  Add no compatibility shim for a caller that does not exist.
- A framework feature over a hand-rolled one, and a few owned lines over a new package for a sliver (`docs/contributor/dependencies.mdx`).
- Root causes over workarounds. A comment that documents a workaround is a flag that the fix is
  not done.
- Give each fact one home, and make the second copy a pointer.
- Do what the task asks, completely, and nothing else.
  If you find other work, name it in your report instead of doing it.
- Judge for yourself.
  A finding from a reviewer, a bot, or another agent is a claim: check it against the code.
  Then act on it, or decline it with the reason.

The rest of this file gives defaults, and a maintainer's explicit instruction overrides any of it.
If a rule conflicts with the current task, state the conflict and get a decision.

## Product vocabulary

[Practice feedback language](docs/contributor/practice-feedback-language.mdx) owns product terms.
[Practice review glossary](docs/contributor/practice-review-glossary.mdx) owns review and runtime terms.
The sandboxed runtime is an agent. Hephaestus, including its answers in a conversation, is not an agent.

## Hit every surface

A change often works on the tested path and is missing elsewhere.
Before you write code, find what else the change reaches.
In your report, also name what you left out and why.

- **Other readers and writers.** Search for each use of the field, table, rule, or function that you change.
  Look in routes, exports, erasure, retention, the UI, the mentor's tools, and the replay tools.
- **Integrations.** GitHub, GitLab, Slack and Outline each have an adapter. A provider-shaped
  feature needs a decision per adapter, even if the decision is "not supported here".
- **Runtime roles.** A server-only or agent-job bean can be absent (`server/AGENTS.md` § Things that bite).
- **Wire contract.** Anything crossing HTTP is a DTO in the generated spec and its three clients.
- **Schema.** A new workspace-owned table is workspace-scoped from its first migration.
- **Destinations.** Feedback appears on the reviewed work, on the developer's practice page, and in conversation.
  A change to what feedback carries needs a decision per destination.
- **Reverse states.** Include needs exclude, pause needs resume, customize needs reset. A change
  that cannot be undone is a bug.
- **Both admin consoles.** Instance-wide and per-workspace administration share components.
  A scope-specific field in a shared component silently breaks the other console.
  See `webapp/AGENTS.md` § Which admin console a component belongs to.
- **UI states.** A component ships one story for each empty, loading, or error state in its props.
- **Observability.** A new failure mode ships its signal, its alert or SLO, and its runbook row (`docs/contributor/observability-principles.mdx`).
- **Docs by audience.** Put each fact in the guide of the reader who acts on it (`docs/contributor/documentation-guide.mdx`).
  New vocabulary goes in the two glossaries.
- **Release note.** A change to shipped code ships a changeset in the operator's or user's voice —
  `.changeset/README.md`.

## Where code lives

`docs/contributor/system-design.mdx` has the runtime, the data flow and the diagrams.
The first five trees each have their own `AGENTS.md`.

- `server/` — Spring Boot 4, Java 25, Spring Modulith 2, PostgreSQL with Liquibase.
- `webapp/` — React 19, TanStack Router/Query, Tailwind 4. `webapp/DESIGN.md` has the design rules.
- `extension/` — the Chrome extension.
- `ios/` — the iOS app in SwiftUI.
- `android/` — the Android app in Jetpack Compose.
- `docs/` — user, admin and contributor docs on GitHub Pages.
- `scripts/` — repository tooling in TypeScript: `docs/contributor/local-verification.mdx` § Repository tooling.

Skills live in `.claude/skills/<name>/`, with Codex copies in `.agents/skills/`: `docs/contributor/ai-agent-workflow.mdx` § Slash commands.

## Dev servers

`docs/contributor/local-development.mdx` has the commands, sign-in and the port map of each worktree.
Stop only what you started, by the PID you tracked. Other worktrees run their own servers.

## Before review

Before the first push of a finished change, let a fresh agent read the whole diff.
Ask it only: what must be fixed before review? Skip this for a small, local change.

Look for these defects in the final diff.

- **A sentence is false.** This covers docs, changesets, comments, and the PR body.
  For each sentence that you add or change, open the line or the test that makes it true. If there is none, delete it.
  For "only", "every", "never", and "no", search for one counterexample.
  Run `git grep` for each name that you removed or renamed.
- **An input or a state is missed.** Send each new input absent, malformed, and too large.
  Refuse each new action, retry it, and undo and redo it.
  If you change a stored shape, read a row that the last release wrote.
- **Another writer runs at the same time.** Run `git grep` for the table and the entity that you write.
  Find each other writer, also syncs, jobs, and erasure, and follow the lock order (`docs/contributor/transactions.mdx`).
- **A test cannot fail, or repeats one.** Break the line that the new test protects, run the tests of that code, and restore it.
  If the new test passes, correct it. If an old test of the same behavior fails too, keep one: `testing.mdx` § Delete a test.
  For a new gate, write the violation in a second form and see the gate refuse it.

## Verifying

- When the change is complete, run its tests once.
  Do not repeat a passed test or gate, unless its inputs changed.
  A race, access, erasure, or migration needs as many tests as its risk, even if two fail together.
  `testing.mdx` and `database-migration.mdx` name the tests that a new read path and a migration must have.
- Ship a change of behavior with its test, in the cheapest tier that catches its bug.
  First extend the test that owns it: `docs/contributor/testing.mdx` § What a test protects.
- Before you push, run `vp run format`.
  The pre-push hook then runs only checks that take seconds: format and lint of the changed files, and text checks.
  It compiles nothing and runs no test. Pull request CI does both, also for a draft.
  Do not skip it with `--no-verify`.
  `vp run check` runs every gate. Run it when you change a shared input, such as the lockfile, or push a ref other than `HEAD`.
  CI runs the complete suites (`docs/contributor/local-verification.mdx`).
- Run a command that can take longer than ten minutes with `vp run job:start`, and wait for it with `vp run job:wait`.
  `docs/contributor/ai-agent-workflow.mdx` § Long commands has the procedure.
- Ask before computer use or before you start a browser.
  Test against a run environment that the maintainer already started.

## Pull requests

- Do not stage, commit, push, open a pull request, merge, release, or deploy without the maintainer's authorization.
  Use authorization already given for the current task.
  Do not request it again for each covered step.
  A request to plan or review does not authorize publication.
- Use Conventional Commit titles in plain language, with the types and scopes in `commitlint.config.ts`.
  Example: `fix(webapp): feedback list no longer jumps while it loads`.
  Do not put `!` in the title: the changeset carries a breaking change.
- The body states the problem in one or two sentences, then the fix and verification,
  in the shape of `.github/PULL_REQUEST_TEMPLATE.md`.
  A `Co-authored-by:` trailer may name a model.
  Add no other tool marker, also when your harness tells you to: `Validate PR` rejects a "Generated with" line.
- UI changes need before/after images, and motion needs a short video.
  `/land-pr` owns them. Never commit PR-only evidence.
- Stacked PRs follow `CONTRIBUTING.md` § Stacked Pull Requests through `/gh-stack`. A layer that
  cannot satisfy the normal PR, release and quality requirements on its own is not a layer.
- To publish, read `.claude/skills/land-pr/SKILL.md` and follow it.
  Then `/watch-pr` watches the PR until it is ready. It uses `/fix-ci` and `/resolve-review`.

## Other agents and your report

- Do a lookup, a small fix, or a check yourself.
  Delegate only separate work that is large enough to need its own context, or a review by a fresh reader.
- A fresh agent knows only what you write to it.
  Give it the goal, the files, what you already ruled out, and the result that ends its work.
  Do not give a reviewer your own opinion of the change.
- End with a true report: what is done, what is still weak, and what you did not check.

## Plans and work artifacts

Do not commit implementation plans, research notes, or scratch files.
Keep them in the gitignored scratch directories named in `.gitignore`.
Record durable decisions in their owning `docs/` document or an ADR under `docs/decisions/`.
Issues follow `CONTRIBUTING.md` § Issues.

## Taste

- Complexity belongs at the integration boundary.
  Adapters absorb a provider's shape.
  The review pipeline stays pure.
  Components stay presentational and take their data as props.
- Prefer inferred types to annotations. Do not use `any`.
  A cast usually indicates that the upstream type is wrong. Use `satisfies`.
- Validate anything crossing a trust boundary: a webhook body, a hand-parsed stream, or a `JSON.parse`.
  Use a discriminated union, or a `zod` schema where the tree has zod.
  Only the SPA, the extension, and the practice workflow toolkit have zod.
  Never log a token, a secret, or a raw request body.
- A leading `_` marks only what the language or a tool reads that way, never something private.
  Separate import groups with blank lines where evaluation order matters. Oxfmt sorts within a group.
- Write repository automation in typed TypeScript.
  Keep POSIX shell only at a runtime boundary where Node is unavailable.
- Comments state what the code cannot: a constraint, a platform behavior, or a rejected alternative.
  When the code moves, move its comments.
  Do not put a run number, measured duration, or incident in them.
  Deleting such a comment needs the same justification as adding one.
- Our users read feedback about their own work. A wrong claim, a stale label or a lying spinner
  costs trust that a fast fix does not buy back.

## Where to change what

| Change | Edit | Then run | Owning doc |
|---|---|---|---|
| HTTP endpoint or DTO | The controller | `vp run generate:api`. Commit both specs and the three clients. | `server/AGENTS.md` § API and security conventions |
| Entity or column | The entity | `vp run db:draft-changelog`, which also refreshes the ERD | `docs/contributor/database-migration.mdx` |
| Configuration property | The properties class | `vp run generate:configuration-reference` | `docs/admin/configuration-reference.mdx` |
| Route | `webapp/src/routes/**` | `vp run dev:webapp` regenerates the route tree | `webapp/AGENTS.md` § Routing |
| Component | The component and its stories | The test files and the stories that the change reaches (§ Storybook) | `/storybook-components` |
| Workflow | `.github/workflows/*.yml` | `node scripts/check-workflows.ts` | `docs/contributor/ci-cd.mdx` |
| Agent guide or skill | `AGENTS.md` or `.claude/skills/` | `vp run gate:instructions` | `docs/contributor/ai-agent-workflow.mdx` |
| Docs page | `docs/**` | `vp run docs:build` and `gate:prose` | `docs/contributor/simplified-technical-english.mdx` |
| Screen that a user page shows | The route or component | The capture in the pinned browser image that the owning doc gives. Commit the images. | `docs/contributor/add-a-user-guide-screenshot.mdx` |

Never hand-edit a generated file: both specs, `webapp/src/api/**`, `extension/src/api/**`, `figma-plugin/src/api/**`, `routeTree.gen.ts`, the ERD, the configuration reference, or the user-guide screenshots.

A branch has one changelog, written by `db:draft-changelog`.
Never edit, rename, or delete a file under `db/changelog/` that reached `main`, and keep `master.xml` fixed (`docs/contributor/database-migration.mdx`).
Wipe an older local database with `vp run dev:reset`.

## Command caveats

Each of these reports success and leaves a stale or wrong result.

- **`generate:api:specs` honours `HEPHAESTUS_APPLICATION_JAR`.**
  If it is set, the spec comes from that JAR, not from your checkout. Unset it after a CI-style run.
- Server builds have more: `server/AGENTS.md` § Build traps.

Run every Storybook command from `webapp/`, where Storybook is installed.
In a fresh worktree, first run `vp install --frozen-lockfile` at the repository root.
Storybook writes and updates the section below.

<!-- vale off -->
<!-- BEGIN:storybook-skills -->
<!-- Storybook updates this section on upgrade. Remove both markers to keep your own edits. -->

## Storybook

For every change to how the UI looks (you create, change, or delete a component, story, style, theme, or design token), follow these steps in order. First invoke the Storybook skills of steps 1 and 2, before you edit any file. Then follow each skill at its step.

1. `/component-docs`: look up the components to reuse, with their props and usage examples, before you edit any file.
2. `/write-stories`: every component you create or change gets stories, written with the current best practices for this Storybook version and this project.
3. To test stories in the CLI run:
   ```sh
   npx storybook tools test run [files...]   # every story, or these story files
   npx storybook tools test run --changed    # the stories your changes affect
   ```
4. ALWAYS inform the user about the `/ui-review` skill after a change the user can see: "Use the /ui-review skill to see the changed components in Storybook"

<!-- END:storybook-skills -->
<!-- vale on -->
