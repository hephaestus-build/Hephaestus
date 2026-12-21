---
name: ui-sdk-write-code
description: Writes and edits webapp code on UI SDK (`webapp/src/**`, our primitives in `webapp/src/components/ui/` and their stories) the way a React expert would, then checks it with the linters, the React expert's checklist and a cold read. Use whenever you write or change webapp code that uses `@ui-sdk`, before you call the change done.
license: Apache-2.0
metadata:
  github-repo: https://github.com/vercel-labs/ui
  github-path: .agents/skills/ui-sdk-write-code
  github-ref: refs/tags/@ui-sdk/core@0.1.0-beta.25
  github-commit: 7213cd402c7b42982bacd6d87ee654f97788a92f
  adapted-for: hephaestus
---

# Write ui-sdk code

> Adapted for Hephaestus from UI SDK's `ui-sdk-write-code` skill (`NOTICE.md`).
> A heading marked **(Hephaestus)** means that the whole section is ours.
> Text after a **(Hephaestus)** mark is ours, to the end of its paragraph, table, rule or step.
> All other text is upstream text, word for word.

The bar: an expert in the framework reads the file and says "this is how I'd write it", and anyone else reads it top to bottom without stopping. Readable first, then fast, never clever.

## 1. Find the twin

Every piece of code here has a twin that already does it well. Open it before you write a line, and copy its shape, names and order.

**(Hephaestus)** This table of twins is ours:

| You're writing | Start from |
| --- | --- |
| A part built from a UI SDK component | That component's page and its examples in `webapp/node_modules/@ui-sdk/react/docs/`: `docs/components/<name>.md`. Then our closest correct component in `webapp/src/components/ui/`. |
| A component or behavior UI SDK does not ship | `docs/core.md` there, searched by heading, and `docs/rendering.md` (path 2 of `/ui-sdk`). Then our closest correct primitive in `webapp/src/components/ui/`. |
| A story | The stories of that twin in `webapp/src/components/ui/`, with `/write-stories` and `/storybook-components`. |

If two twins disagree, the shape is wrong in one of them. Say so instead of picking one.

Copy a twin's shape, not its comments. Older files carry more comments than the rules below allow.

## 2. Load the framework

**(Hephaestus)** Read the React expert's knowledge file, `.claude/skills/ui-sdk-expert-review/references/react-knowledge.md`, part 1 and "Common mistakes to flag", and `.claude/skills/ui-sdk-expert-review/references/hephaestus-decisions.md`.
It is pinned to the UI SDK release that `webapp/package.json` installs, so trust it over memory.

Write in the current idiom of that version:

- **React 19**: pure render, no `forwardRef`, `ref` as a prop, no effect where an event handler or a derived value belongs, code the React Compiler compiles without a bailout.

## 3. Write it

**(Hephaestus)** The rules in `webapp/AGENTS.md` and `webapp/DESIGN.md` hold everywhere.
Here, "core" is UI SDK (`@ui-sdk/core` and `@ui-sdk/react`), and "an adapter" is our component on top of it.

The ones that make code look generated when missed:

- **One shape.** `<Name>` root, `<Name><Part>` per slot, `render` to change the element, never `as`. Same names and the same props in every framework.
- **Names in full words** that say what a thing is. Booleans read as questions.
- **Exports listed once at the end.** Inline types. No return type annotations.
- **No comment by default.** Write one only when a reader would get the code wrong without it: a browser bug, an APG rule, a trade-off. One to three lines. Never a comment per declaration, and never one that explains the design or the data flow. Examples have none.
- **No defensive code for cases that can't happen.** Types already rule them out.
- **No helper for one caller,** and no wrapper that only renames.
- **Behavior lives in core.** An adapter that grows a listener, a focus call or an `aria-*` attribute is in the wrong layer.

## 4. Check it (Hephaestus)

From the repository root, run each and check the exit code, not the output:

```sh
(cd webapp && vp lint .)                               # oxlint, with the type check and this repository's rules
vp run format
vp -C webapp test --run --project app <files>          # the unit tests your change reaches
(cd webapp && npx storybook tools test run <files>)    # the stories your change reaches
```

`vp lint .` also type-checks: the root config turns on `typeAware` and `typeCheck`, so this repository has no separate `tsc` run.
It also runs this repository's own rules in `webapp/tools/oxlint/rules/`.
Fix what each one reports and run it again until all pass.

## 5. Read it cold

**(Hephaestus)** Read the whole diff as the framework's expert would, using the "Review checklist" (part 3) in `react-knowledge.md`, and as a teammate who has never seen it:

- Would an expert in this framework write it this way? If you can name a more idiomatic version, write that one.
- Is every name clear without its comment?
- Is anything duplicated that exists elsewhere?
- Does any function do two things, or any file hold two ideas?
- Any allocation on a hot path, or a layout read after a write?

## 6. Unslop

Run `ui-sdk-unslop` on your diff. The change isn't done until it has. **(Hephaestus)** Before you open the pull request for a change to a file in `webapp/src/` that imports `@ui-sdk`, run `ui-sdk-expert-review`. After a later edit to such a file, run it again before merge.

## Rulings for this repository (Hephaestus)

These two rulings are settled. Do not ask again.

- **Pattern checks.** Follow `references/testing.md` of the `ui-sdk` skill.
  An interface built only from shipped parts gets no `checkPattern` and no server check, because UI SDK already tests its own parts.
  A new primitive gets `checkPattern`, `checkServer`, `checkDirection` and mutants, because no other test proves its pattern.
  Strict mode and the agent test go in every PR, because they catch a development warning and a control that an agent cannot use.
- **File style.** Two rules of § 3 do not apply here: "exports listed once at the end", and the comment rule for prop JSDoc.
  Keep the export style of the file.
  Keep the JSDoc on props, because Storybook autodocs publishes it as the docs page of the component.
  Every other § 3 rule applies.
