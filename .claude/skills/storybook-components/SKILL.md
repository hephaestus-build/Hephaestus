---
name: storybook-components
description: >
  This repository's component API rules on top of Storybook's own skills, for the Hephaestus
  webapp: props and state shape, slots, the vocabulary registries, accessibility, traps, and the
  rubric for grading a webapp diff. Use with `/write-stories` when a change designs props or
  writes stories under `webapp/src/areas/**` or `webapp/src/components/**`, and when grading a webapp diff.
metadata:
  source: internal
  version: "1.0.0"
---

# Storybook + component API

Follow the [writing standard](../../../docs/contributor/simplified-technical-english.mdx) for all prose.

Storybook's skills own the workflow: `/component-docs` to find a component to reuse, `/write-stories`,
`/test-stories` and `/ui-review` (the root `AGENTS.md` section). Run them from `webapp/`.
This skill adds only what this repository decides on top of them.

**One conflict with `/write-stories`:** it mocks the network for a component that fetches.
Here a component never fetches, and a story file installs no MSW handlers
(`webapp/AGENTS.md` § Container/presentation split). `gate:components` fails such a story file.
Pass the data as props, and test the request in a route test.

Load the one file that answers your question.

| File | The question it answers |
|---|---|
| `rules/props-state-shape.md` | What shape should this prop be — object or scalars, union or flags, controlled or not — and does it deserve to exist? |
| `rules/composition-and-slots.md` | Should this be `children`, a prop, a slot, context, or a compound API — and what does a slotted element owe the primitive? |
| `rules/vocabulary-registries.md` | Where do a status's label, icon and colour come from, and when does a badge render nothing? |
| `rules/story-titles.md` | Where does this story land in the sidebar? |
| `rules/story-args-and-coverage.md` | Which states earn a story, and how do the Controls stay wired to the real component? |
| `rules/primitive-docs.md` | What does a primitive in `ui/` owe its docs page: the JSDoc, the anatomy, the states and the keyboard plays? |
| `rules/play-assertions.md` | Can this play function fail, and how do I assert against a portal or a just-opened overlay? |
| `rules/a11y.md` | What does axe not catch here, and what must a component name for itself? |
| `vp exec modern-web-guidance retrieve <id>` | What does the platform do natively here (forms, dialogs, focus, IME, text scale)? The pinned guides from the browser vendors. `list` names the ids. Never `npx` it: that skips the pin. |
| `traps.md` | Something passed that should not have. Read this before debugging a green-but-wrong story. |
| `RUBRIC.md` | Grading a diff across nine dimensions, D→A+, with the anti-criteria that look like quality and are not. |

## Already enforced — do not re-litigate, and do not restate in prose

These fail `vp run check`. Treat a violation as a build error, not a style opinion, and do not
write a guideline that repeats one.

The house rules are registered in `webapp/tools/oxlint/index.ts` — read it rather than trusting a
list, since a rule can be added without this file changing. Those that reach a story file:

- Story files are CSF 4: `const meta = preview.meta({ component: X, … })` with
  `import preview from "#.storybook/preview"`, and `export const Default = meta.story({ … })`.
  The factories infer the props. Thus, a story that omits a required prop is a type error.
  Meta `args` may set only the props that every member of a props union has. A play function or decorator
  shared by several stories takes `StoryContext<XProps>` from `@storybook/react-vite`.
- `hephaestus/play-must-assert` — a `play` that never reaches an assertion. It reads a `getBy*` used
  as a click target as an assertion, so it holds only the floor. Whether the play checks the
  **outcome** is still a review question.
- `hephaestus/no-story-a11y-override` — `parameters.a11y` or `globals.a11y` on a meta or a story.
  Either one alone takes the component out of the accessibility suite while it still reports green.
- `hephaestus/no-redundant-in-the-document` — `expect(getBy…).toBeInTheDocument()`. A bare
  `await expect(getBy…)` is `vitest/valid-expect`, which catches it for every subject.
- `hephaestus/no-within-canvas-element` — `within(canvasElement)` when the play function was handed
  `canvas`.
- `hephaestus/prefer-auto-story-title` — any `title` on a meta. The sidebar mirrors the source tree.
- `hephaestus/no-nondeterministic-render` — `new Date()`, `Date.now()` or `Math.random()` at module
  scope or in render. A story takes its clock from `@/stories/story-clock`.
- `hephaestus/svg-needs-accessible-name` — an inline `<svg>` with neither `aria-hidden` nor a name.

The ones that only make sense in a story file are scoped to `**/*.stories.tsx` in the `overrides`
block of `webapp/.oxlintrc.json` rather than named in its top-level `rules`. A house rule missing
from both is simply off, and nothing reports that.

Beyond oxlint:

- `scripts/check-story-prose.ts` (`gate:stories`) — `<p>` in a comment Storybook publishes, and two
  story files that Storybook would file under one sidebar node.
- `scripts/check-presentational-components.ts` (`gate:components`) — a component importing the
  query layer, and a story installing MSW handlers. Its allowlist is shrink-only.
- `webapp/.storybook/preview.tsx` sets `a11y: { test: "error" }` project-wide. Adding a per-story
  override is a finding, not a fix.

## Not here

`/composition-patterns` owns the React 19 API shape (`react19-no-forwardref`), render props, and
the generic compound-component pattern. This skill states only what those cost *here*.
