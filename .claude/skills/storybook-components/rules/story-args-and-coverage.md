# What earns a story, and how the Controls stay real

## Which states earn a story

Not "default / all variants / loading / error / edge cases" — that list is uncheckable and half of it
does not apply to any given component. Enumerate what the component can actually do:

- every branch of its own state union, and every value of every `variant`-style enum.
- the two content edges the layout can lose to: the longest realistic string, and the empty collection.
- the 320px reflow viewport **where the component has a horizontal axis** — a row of chips, a toolbar,
  a table. A centred badge does not need one.

A fifth variant story that reaches no new branch adds a Chromatic snapshot and a maintenance edge and
nothing else. One story and no play, for a component with branches, is the actual defect.

**Reflow viewport, house form:** `globals: { viewport: { value: "reflow" } }`.
This is the only form the tree uses. The preview starts every story on `desktop` (1440 px). Storybook 11 ignores the old `parameters.viewport.defaultViewport`, so a story that still sets it runs at the desktop width.
Set it on the meta to cover a whole file, or on the one story that needs it. Pair it with `parameters: { chromatic: { viewports: [320] } }` when the snapshot is the point.

**A primitive is not an exception.** `webapp/src/components/ui/` is our primitive layer (ADR 0171).
Its story proves the keyboard and ARIA contract (`webapp/DESIGN.md` § Component contract).

`gate:stories` (`scripts/check-story-states.ts`) enforces the loading, error and empty part.
It requires a sibling story that sets each state that a component's props carry:

- **Loading:** a prop `isLoading` or `loading`, or a `status` or `state` of `"loading"`.
  `isPending` is not a signal, because on a form it means that a submit is in flight.
- **Error:** a prop `error` or `isError`, a prop that ends in `Error` (`serverError`), or a `status` or `state` of `"error"`.
- **Empty:** a `status` or `state` of `"empty"`.

A story covers a state when its args set that state by the same rules.
Its args are the meta's args with its own args on top, one top-level prop at a time, as Storybook resolves them.
Thus, a meta default covers a state only through a story that does not override that prop.
The props that its `render` passes to the component under test count too.
Data for a child part, a control in `argTypes` and a `play` function set nothing.
Its name decides nothing, so a story keeps the name of its domain state, such as `Checking` or `CheckRefused`.

A component whose props cannot show a state needs no story for it. Do not add a prop to get one.
Cover a state that the parent owns in the parent's story.

## The Controls must drive the real component

- **A `render` that ignores `args` disables the Controls panel**, which is most of a story's
  documentation value. Prefer `args` alone. When a story needs a wrapper, spread:
  `render: (args) => <Harness {...args} />`. Keep at least one story per file driven by meta args
  (`export const Default = meta.story();`).
- **`autodocs` publishes the `component`'s props.** If the stories render a test harness, point `component` at the real component or drop `autodocs`.
  Do not publish the harness's props as if they were the API. A file that opts out says why in its meta
  (`webapp/src/components/admin/practice-editor/SortableCatalogTree.stories.tsx`).
- **`layout: "centered"` for an isolated component, `"fullscreen"` for a page-level one.** The default padded layout gives a page-level story a margin that production does not have.
  Thus, a full-bleed header or sticky footer can look right in Storybook but wrong in the app.
- **A controlled component closes its own loop** through `Stateful` / `StatefulPatch`
  (`webapp/src/stories/stateful.tsx`), so the control moves the component *and* the `fn()` spy in `meta.args`
  still fires.

**The swallowed spy.** A hand-rolled stateful wrapper that *overrides* a callback from `args` makes the `fn()` in `meta.args` unreachable.
You can never assert that spy, and the Actions panel stays empty.
The file still looks well instrumented. To find it: for each `fn()` in `meta.args`, grep the file for a
JSX attribute of the same name that is **not** `{...args}`.
`webapp/src/components/admin/practice-editor/PracticeGuideEditor.stories.tsx` shows the shape that stays
instrumented: it spreads `{...args}`, calls the spy, and patches only the props it holds state for.

## `argTypes` where a prop is explorable, and nowhere else

Add `argTypes` to **correct** wrong docgen inference or to make a genuinely explorable prop explorable.
Examples include a union rendered as a free-text box or an object arg that should be `control: false`. Do not add them to restate what inference already produced.
Never put a default in `argTypes.defaultValue`.
The Controls panel reads `args`, so a default there renders only in the docs table.
Thus, the story and its published documentation disagree about what the component received.

A component whose one prop is a domain object (`StatusDef`, a `ReactNode`) gains nothing from
`argTypes`. There is no useful control for a `Pick<Wire, …>`. A minority of story files use them, which
is the right shape — this is not a coverage number to raise.

Controls exist because the story is args-driven —

*"To use Controls, you need to write your stories
using args"*

 Source: storybook.js.org/docs/essentials/controls.

Their types come from the `component` annotation. `argTypes` are the correction layer, not the source.
