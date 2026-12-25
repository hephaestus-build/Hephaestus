---
name: ui-sdk-expert-review
description: Reviews a webapp change with UI SDK's React expert, on the files in `webapp/src/` that import `@ui-sdk`. Use before you open the pull request for a change to such a file, after a later edit to one, or when asked for an expert review. Pass a base ref, files, or nothing.
license: Apache-2.0
metadata:
  github-repo: https://github.com/vercel-labs/ui
  github-path: .agents/skills/ui-sdk-expert-review
  github-ref: refs/tags/@ui-sdk/core@0.1.0-beta.25
  github-commit: 7213cd402c7b42982bacd6d87ee654f97788a92f
  adapted-for: hephaestus
---

# ui-sdk: expert review

> Adapted for Hephaestus from UI SDK's `ui-sdk-expert-review` skill (`NOTICE.md`).
> A heading marked **(Hephaestus)** means that the whole section is ours.
> Text after a **(Hephaestus)** mark is ours, to the end of its paragraph, table, rule or step.
> All other text is upstream text, word for word.

**(Hephaestus)** Run the React expert on what changed.
Who it is: `.claude/agents/ui-sdk-react-expert.md`.
What it knows: `.claude/skills/ui-sdk-expert-review/references/react-knowledge.md`.
What is decided: `.claude/skills/ui-sdk-expert-review/references/hephaestus-decisions.md`.
You orchestrate; the experts review.

## 1. Find the scope (Hephaestus)

If you are given files, they are the scope. Leave the `git diff` out of the prompt in § 2, so the expert reads them whole.
Otherwise, the scope is every file in `webapp/src/` that the change touches and that imports `@ui-sdk`.
The base is `origin/main` unless you are given a ref.
The command and the expert's worktree read commits.
If you may commit, commit your own change on its branch before this review. If not, give the changed files that import `@ui-sdk`.

```sh
git diff --name-only --diff-filter=d <base>...HEAD -- webapp/src | xargs grep -l "@ui-sdk"
```

An empty list means no expert is needed: say so and stop.

If they did not run since the last edit, run the lint rules, so the expert spends its review on what a linter can't catch:

```sh
cd webapp && vp lint .
```

## 2. Ask the experts (Hephaestus)

Spawn the `ui-sdk-react-expert` agent in the background (in a harness without named agents, a general-purpose agent told to read `.claude/agents/ui-sdk-react-expert.md` first and act as it; with no agents at all, read it and act as it yourself). Prompt:

```
Review mode. Scope: git diff <base>...HEAD -- <files>.
Your files: <files>.
Don't report anything hephaestus-decisions.md lists, or these lint findings: <findings, or none>.
```

The expert works in its own worktree when it writes throwaway tests (`git worktree add ../ui-sdk-expert-react HEAD`), with its own ports. If a file that you were given has uncommitted work, copy it there first.

## 3. Collect

1. One table: framework, verdict, proven findings by rank, suspected, revisit.
2. Dedupe across experts: a finding in core that several experts report is one item, listed once, with every framework it reaches.
3. **(Hephaestus)** If you own the change, decide each finding yourself (§ 4). If not, give the table to the person who asked, and change nothing.

## 4. After triage

Each finding goes one of three ways, in the same turn:

- **Fix now**: fix it with its proof as the test.
- **Later**: one line under "Known and open" in that expert's `decisions.md`.
- **Won't do / decided otherwise**: one line under "Settled" in `decisions.md`, with the reason, so no expert raises it again.

**(Hephaestus)** Here, `decisions.md` is `hephaestus-decisions.md`.
If the expert said `react-knowledge.md` is wrong, add one line under "Known and open" that says what is wrong.
Do not edit `react-knowledge.md`: it is UI SDK's file at the pinned commit, and the next UI SDK bump replaces it.
