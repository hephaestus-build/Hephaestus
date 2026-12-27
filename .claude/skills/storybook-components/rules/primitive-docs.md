# What a primitive's docs page holds

A primitive is a component in `webapp/src/components/ui/` (ADR 0171).
Its docs page is the one place where a developer, a designer and an agent learn when to use it and how it behaves.
Storybook builds that page from two sources, so each fact has one home:

- **The component's JSDoc** in `ui/<name>.tsx` holds the words: what it is, when to use it, when not, and the links.
  Autodocs shows it at the top of the page, and the [Storybook manifest](https://storybook.js.org/docs/ai/best-practices) gives it to agents.
- **The story file** `ui/<name>.stories.tsx` holds the proof: the parts, the props, each variant and state, and the plays.

`gate:stories` runs `scripts/check-primitive-stories.ts`. It fails a primitive whose story file or JSDoc misses a part that this page marks **checked**.
Add the primitive to the live gallery in `webapp/src/stories/primitive-groups.ts` and its example in `webapp/src/stories/PrimitivePreviews.tsx`.
Keep overlays closed until the reader opens them. Check the example at 320 px in both reading directions.

## The JSDoc

Put it on the component that `meta.component` names: the root part.

```tsx
/**
 * One row of a few choices, of which one is checked, with an indicator that slides to it.
 *
 * **Use it** to switch between two to five views or settings that apply at once, like a time range.
 * **Not for** a choice that a form submits, or more than five options: use `RadioGroup` or `Select`.
 *
 * Do: label each item with a word or two. Don't: put it in a toolbar, where its arrow keys change.
 *
 * [APG radio group](https://www.w3.org/WAI/ARIA/apg/patterns/radio/) · [UI SDK](https://ui-sdk.dev/docs/react/components/segmented-control)
 */
function SegmentedControl(…)
```

- **Checked:** a line that starts with `**Use it**` and a line that starts with `**Not for**`.
  The **Not for** line names the alternative. A reader who has the wrong component needs the right one, not a refusal.
- **Checked:** a link to `https://ui-sdk.dev/docs/react/components/<entry>` when the primitive renders a UI SDK component.
  An owned primitive (ADR 0171 decision 3, such as `card` or `table`) names the pattern it follows instead, if one exists.
- The APG link names the pattern that the plays check. Use the [APG pattern index](https://www.w3.org/WAI/ARIA/apg/patterns/).
- Do and don't go in the JSDoc as one line each, in words. Never render a "don't" as a story: every story runs the accessibility suite, and a rendered misuse is an example that someone copies.
- Write the words for the reader who chooses a component. Say nothing that the props table already says.

## The story file

```tsx
const meta = preview.meta({
	component: SegmentedControl,
	subcomponents: { SegmentedControlItem },
	tags: ["autodocs"],
	args: { "aria-label": "Time range", defaultValue: "30", onValueChange: fn() },
	render: (args) => …,
});
```

- **Checked:** `tags: ["autodocs"]` on the meta. The preview does not turn on autodocs for every file, and a primitive without a docs page has no page for the manifest.
- **Checked:** `subcomponents` names every other part that the primitive file exports. It is the anatomy: the docs page shows a props table for each part.
- `meta.component` is the root part. Never name a wrapper or a harness there (DESIGN.md § Component contract).
- **Checked:** a story with `globals: { theme: "dark" }`. Name it `DarkMode`. If it repeats a light example, set `tags: ["!dev", "!autodocs"]` to keep the visual test out of the sidebar and docs.
- **Checked:** for a primitive that renders a UI SDK component that a person operates, a play that drives the keyboard: `checkPattern` from `@ui-sdk/core/testing`, `userEvent.keyboard` or `userEvent.tab`.
  `NOT_OPERATED` in the script names the components that take no input, such as `progress` and `separator`.
  Use `checkPattern(root, "<pattern>")` in `Default` where the SDK knows the pattern. It checks the roles, names, the single tab stop and every key of the pattern.
  Then assert what `checkPattern` does not know: the value that a key chose, and the `details` that the callback got (`expect.objectContaining({ reason: … })`).
- One story per value of each variant axis, or one story that renders every value, with a play that tells them apart.
- One story per state that the props can show: disabled, invalid, pending or loading, empty, error. Only the states that the primitive has. `check-story-states` already fails a missing loading, error or empty story.
- A story at the `reflow` viewport when the primitive has a horizontal axis (`story-args-and-coverage.md`).
- **Agent marks (ADR 0170).** When the primitive renders a control that a caller can mark consequential, one story passes `data-agent-confirm` and asserts that it lands on the element that a person presses. A mark on a wrapper `<div>` protects nothing.
- Name stories by what they show (`Disabled`, `Invalid`, `KeyboardSelection`), and give each a one-line JSDoc that says what the play proves.

## The review question that no check answers

Read the docs page, not the source: run Storybook, or ask `/component-docs` for the component.
Could a developer who never saw this file choose correctly between this primitive and its alternative, and use it without opening the source?
If not, the JSDoc is not done.

## Sources

- Storybook: [Autodocs](https://storybook.js.org/docs/writing-docs/autodocs), [Description block](https://storybook.js.org/docs/api/doc-blocks/doc-block-description) (the JSDoc of the component becomes the description).
- UI SDK: `node_modules/@ui-sdk/react/docs/components/<entry>.md`, published at `https://ui-sdk.dev/docs/react/components/<entry>`. `checkPattern` is documented in `@ui-sdk/core/testing`.
- [WAI-ARIA Authoring Practices patterns](https://www.w3.org/WAI/ARIA/apg/patterns/).
