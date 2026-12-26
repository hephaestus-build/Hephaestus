# Hephaestus design

Hephaestus should feel like a calm, precise view of engineering work. Developers come here to understand feedback, inspect its evidence, and choose what to do next. Quiet surfaces make the work easier to read. Emphasis belongs to an actual action, state, or useful distinction.

## Design principles

People come to Hephaestus to read feedback about their own work.
These principles decide a case that no specific rule below covers.
Where a specific rule exists, that rule wins.
Other documents link to this section and do not restate it.

Each principle rests on a page of the [Apple Human Interface Guidelines](https://developer.apple.com/design/human-interface-guidelines/design-principles) (HIG).
We apply the reasons, not Apple's visual style.
Words follow the [writing standard](../docs/contributor/simplified-technical-english.mdx) and the [product vocabulary](../docs/contributor/practice-feedback-language.mdx).

**1. The work comes first.**
Feedback, its evidence, and the next step get the space and the attention.
Chrome, brand, and decoration step back. § Practice surfaces palette owns the accent.

- Do: the Ask Hephaestus button stays off admin, settings, and legal pages.
- Do not: animate the Hephaestus mark beside a settings row.
- Rests on: [Design principles](https://developer.apple.com/design/human-interface-guidelines/design-principles), [Branding](https://developer.apple.com/design/human-interface-guidelines/branding).

**2. Say only what is true.**
A label, a status, or a progress line states what the record shows, and nothing more.
`AGENTS.md` § What we will not compromise on, item 1, owns what feedback may claim.

- Do: while an answer waits, its status line counts the wait and shows no invented progress.
- Do not: show "No users" while later pages still load. `AdminUsersTable` shows "Searching all users…" instead.
- Rests on: [Feedback](https://developer.apple.com/design/human-interface-guidelines/feedback), [Progress indicators](https://developer.apple.com/design/human-interface-guidelines/progress-indicators).

**3. Spend attention in proportion to the consequence.**
A routine action that the person can reverse runs at once and offers Undo.
A dialog holds a focused task, such as a form.
A dialog also confirms a consequence that is hard to take back, or that changes who has access.

Motion shows where something came from, or that work is in progress.
Attention motion plays once. Progress motion runs only while the work runs.
ADR 0027 owns where the outcome of a write appears, and § Motion owns timings and reduced motion.

- Do: `WorkspaceChangeRoleDialog` confirms a role change before it grants access.
- Do not: ask "Hide this person?" in a dialog and then also offer Undo.
- Do: `ArrivalHighlight` sweeps once over the card that a link opened.
- Do not: play the Hephaestus mark's idle float and wobble each time the Ask Hephaestus panel opens.
- Rests on: [Alerts](https://developer.apple.com/design/human-interface-guidelines/alerts), [Modality](https://developer.apple.com/design/human-interface-guidelines/modality), [Motion](https://developer.apple.com/design/human-interface-guidelines/motion), [Undo and redo](https://developer.apple.com/design/human-interface-guidelines/undo-and-redo).

**4. The person stays in control of their feedback.**
A developer can see why feedback was raised, disagree with it, and choose a response.
Nothing makes them agree before they continue, and nothing they must read leaves on a timer.
`AGENTS.md` § Hit every surface owns reverse states.

- Do: `PracticeFeedbackCard` shows "Why this was raised" and offers Disagree beside its other answers.
- Do not: put the only notice of a scheduled account deletion in a toast that disappears.
- Rests on: [Design principles](https://developer.apple.com/design/human-interface-guidelines/design-principles), [Accessibility](https://developer.apple.com/design/human-interface-guidelines/accessibility), [Undo and redo](https://developer.apple.com/design/human-interface-guidelines/undo-and-redo).

**5. Say who can see it.**
A surface that shows or collects information about a person says who can see it.
It says so before the person writes, shares, or publishes.

- Do: the disagreement band says "Only you can see your disagreement and your reason".
- Do not: show the Practice profile without a sentence on who else can see it.
- Rests on: [Privacy](https://developer.apple.com/design/human-interface-guidelines/privacy), [Design principles](https://developer.apple.com/design/human-interface-guidelines/design-principles).

## Foundations

The existing system is the starting point:

| Fact | Authoritative owner |
| --- | --- |
| Colors, light/dark roles, shadows, radius and the display face | `src/styles/theme-tokens.css` |
| The body font and integration palettes | `src/styles.css` |
| Control geometry and semantic variants | `src/components/ui/` |
| Brand artwork | `../docs/contributor/brand-assets.mdx` |
| Product language | `../docs/contributor/practice-feedback-language.mdx` |

These owners define the values. A CLI fallback preset or an external design reference does not replace them.

### Hephaestus, the figure

Hephaestus is one figure: a calm flame with two eyes. Use its components for the mark and the living figure. Use the controls of the living figure to change its expression and pose.

| Place | Component |
| --- | --- |
| The product name, the button that opens Hephaestus, an answer, a notice | `HephaestusMark`, 14 to 64 pixels. It is still. |
| The entry in the navigation menu | A line icon, as its neighbors have. The logo and the header button beside it already show the figure. |
| Hephaestus works on an answer | `HephaestusMark` with `state="working"`. It moves for about three seconds and rests again. |
| A public page introduces Hephaestus | `HephaestusFlame`, one time on the page. The page gives a button that pauses it. |
| An admin table, an admin setting, a chart | No figure. A kind of model takes a Lucide icon. |

The figure brings its own color, so it stands on `background`, `card` or `muted` in both color modes.

### Color

The palette is a white ground, warm paper, near-black ink, and ember as the one accent.
The extension and the docs import the same tokens. There is no second palette.

Ember is rare, and it means one of three things: Hephaestus speaks, this is what you selected, or this is the next step.

| Role | Token | Use |
| --- | --- | --- |
| Ground | `background`, `card`, `popover`, `sidebar` | Each surface. A dark layer is lighter than the layer below it. |
| Ink | `foreground`, `primary`, `ring` | Text, the main button, a checked control, and the focus ring. |
| Ember, no words | `brand` | An edge, a dot, or a bar, such as the bar of the selected row. Never text. |
| Ember, words | `highlight` | A link on hover or focus, a count badge, a small icon. |
| Warm paper | `warm`, `highlight-wash` | The next step, the active step, and the row of the latest review. |
| Marked | `marked` | The card that a link opened, for a moment, and selected text. |
| Status | `success`, `warning`, `destructive` | A state, always with its icon and its words. |

- **The main button is ink:** black, and near-white in dark mode. An ember button beside a status or a figure asks for attention twice.
- **Focus is ink.** Thus, it stays visible on a marked surface and does not look like an error.
- **Ember is never a status.** The status tones differ from it in hue. For a color-blind person some of them stay close. Thus, a status always has its icon and its words.
- **No gradient and no glow.** Depth is a `border` and one of two shadows. A card takes `shadow-sm`. A menu, a popover, a docked panel and a toast take `shadow-lg`. A centered dialog has a scrim and no shadow.

Check: `gate:components` measures text, status badges, the control edge and the focus ring on the page, a card and a popover, in both color modes.

### Large headings

`type-display` gives a page title, a level title and a large figure the display face, Funnel Display.
The caller gives the size: `text-3xl` for a page, `text-2xl` for a drawer level, `text-xl` for a section of a long page.
Body text, a card title and a table keep the body font.

### Layers

Each layer uses only the layers above it.

| Layer | Where | What it holds |
| --- | --- | --- |
| Tokens | `src/styles/theme-tokens.css`, `src/styles.css` | A color role with its light and dark values, the radius, the fonts and the easing curves |
| Primitives | `src/components/ui/` | One control or surface, with UI SDK's shape and our look (§ Behavior layer). It knows no product word and no API type. |
| Shared components | `common/`, `layout/`, `practice-vocabulary/`, `icons/` and `brand/` in `src/components/` | A composite that more than one product area renders, such as `StatusBadge`, `ConfirmDialog` or `PageHeader` |
| Patterns | This document | A recipe for one need, such as a standard page, a drawer level or a loading region. § Composition owners lists them. |
| Product workflows | `src/areas/<area>/` and `src/routes/` | The screens. A route owns the data, and its components take props (`AGENTS.md` § Container/presentation split). |

Three rules keep the layers apart:

- **A product component takes its behavior from a primitive.**
  UI SDK is the only source of primitives (ADR 0171).
  Only `ui/` imports its parts from `@ui-sdk/react/<part>`.
  Product code may import `@ui-sdk/react/primitive` and `@ui-sdk/core` to write a missing primitive with `definePrimitive`.
  A fix in `ui/` does not reach a product file that imports a part directly.
  When `ui/` cannot render what a product file needs, add the part or variant to `ui/`.
  Do not import the SDK part in the product file.

  Check: `no-restricted-imports` in `.oxlintrc.json` refuses Base UI, Radix, cmdk, vaul, sonner, React Aria and Headless UI everywhere, and `@ui-sdk/react/<part>` outside `ui/`.

- **Interaction is UI SDK's, not ours.**
  A primitive in `ui/` is a UI SDK part with our look.
  It holds design tokens, and CSS on `data-slot` and on the state attributes that the part writes (§ Behavior layer).
  It adds no keyboard handler, focus move, ARIA state or interactive role of its own.
  It writes no `role`, `aria-*` or `data-slot` on a UI SDK part: the part writes its own.
  Pass state through the part's props, and style the part from the `data-slot` that it renders.
  The exception is a name: `aria-label`, `aria-labelledby` and `aria-description` replace the name of a part, as UI SDK documents.
  The rule also allows an attribute that a UI SDK docs page writes on a part itself, such as `role="region"` on `ScrollAreaViewport`. Each one is listed in the rule with its page.
  Product code keeps the geometry, the words, the permissions and the business rules.
  When no UI SDK component fits, compose `@ui-sdk/core` behaviors with `definePrimitive`.
  Do not write the handlers by hand.
  In `definePrimitive`, the rule allows two forms: ARIA state that a slot's `attrs` returns, and `roving.focus(key)`.
  An interactive `role` on a slot still counts.

  Check: `hephaestus/owned-interaction` counts the keyboard handlers, focus moves, ARIA state, interactive roles and attributes on UI SDK parts in each file of `src/`.
  `tools/owned-interaction-baseline.json` records the count that each file can keep.
  The baseline equals the code. When you remove interaction code, lower the entry of the file.

  `gate:components` runs `node scripts/owned-interaction-ledger.ts --check`.
  It fails when a count grows or a file is added, compared with the baseline where your branch left `main`.
  Without `--check`, the script prints the baseline per directory.

- **A color role that a component restates for dark mode is a missing token or variant.**
  Use the theme's `highlight-wash` and `success-wash` roles for tinted surfaces.
  Use a primitive variant for pressed controls.
  An image that inverts (`dark:invert`) restates no role.
  Neither does `ModeToggle`, because the theme is its subject.
  Check: a review question. "Does a `dark:` class outside `ui/` restate a color role?"

## Reading data

A table should let someone identify a row, interpret a figure, and inspect the associated work. Identity deserves readable space at a narrow width. A pinned name must still leave room to discover the scrolling figures. A truncated visible name retains its full accessible label.

Visible headers name visual data. Icons and color support those names. They should not require someone to guess what a figure represents. Zero, unknown, stale data and an empty result mean different things. Their existing domain display owners preserve those meanings.

Use the available page width for data and the existing prose measure for explanation. Group controls near what they affect. On a small screen, the primary content should follow the minimum explanation needed to interpret it. Compress spacing before removing meaning.

## Composition owners

| Need | Existing recipe |
| --- | --- |
| Standard page | `StandardPageSurface`, `PageLayout`, `PageHeader`, `Section` in `src/components/layout/` |
| Scrollable data | `Table` and the feature's table composition. The table owns horizontal scroll |
| Empty, error and pending regions | § Loading and errors |
| Contextual levels | § Drawer or route and § Panel regions |
| Practice surface emphasis | § Practice surfaces palette |
| Observable component states | Existing feature stories and `design-system-axes.stories.tsx` |

Standard page recipes apply where the route uses the standard surface. Fullscreen and existing specialized surfaces keep their own layout owners. Contextual navigation follows the individual level's supported contract. This document does not add URL or parent-navigation behavior.

## Component contract

A component is ready when four readers can use it without its source.
They are a developer who renders it, a person who uses it, a keyboard or screen-reader user, and an agent.
Each rule has one owner and one check:

| Rule | Owner | Check |
| --- | --- | --- |
| Empty, loading and error regions | § Loading and errors | `gate:stories` (`scripts/check-story-states.ts`) |
| Props: shape, controlled or uncontrolled, composition, slots | `storybook-components` skill, `rules/` | Its `RUBRIC.md`, in review |
| Variants name a system axis | `AGENTS.md` § `src/components/ui/` is our primitive layer | `shadcn/no-restyle` |
| Hide or disable a control for a role | `AGENTS.md` § Role-based gating | `admin/-route.test.ts`, then a review question |
| Long content, reflow at 320px, dark | `storybook-components` skill, `rules/story-args-and-coverage.md` | A story at the `reflow` viewport, a story with `globals: { theme: "dark" }` |
| UI text and accessible names | [Writing standard](../docs/contributor/simplified-technical-english.mdx) § UI and user-facing text | `hephaestus/ui-text-voice` |
| Contrast of each color role, in light and dark | `src/styles/theme-tokens.css` | `gate:components` runs `scripts/check-theme-tokens.ts`: 4.5:1 for text, 3:1 for a control edge and the ring |
| Words, colors and icons of a status | § Status vocabularies | The `StatusDefs` type requires an icon |
| Motion and reduced motion | § Motion | The story suite runs under reduced motion |
| Undo or confirm a write | § Design principles, item 3 | A route test: an action that offers Undo opens no dialog first |
| Where the outcome of a write appears | ADR 0027 | A route test |
| Agent marks and the agent bridge | ADR 0170 | `no-restricted-imports`, the tests in `src/lib/page-tools/` |

The rules below have no other owner.

**Name a prop for its meaning, from this list.**

| Meaning | Prop |
| --- | --- |
| A write that this control started is in flight | `pending` |
| A region has no data yet | `loading` |
| Shown data is being refreshed | `busy` |
| Open state | `open`, `defaultOpen` and `onOpenChange` |

These are the names that UI SDK and HTML use: a state is an adjective, as in `disabled`.
A product component uses the names of the primitive that it renders, so a route passes `pending={mutation.isPending}`.

For a query, pass one `PanelState` per region. Use `LoadState` when the region keeps cached data during a refresh.
The `no-flat-query-props` lint rule checks boolean declarations. Remove an existing exception when you remove its prop.

**A wrapper keeps the shape of the part that it wraps.**
§ Behavior layer gives the shape. A primitive or a shared component that wraps a part keeps `render`.
It passes `className` and `ref` to its root and passes the change details through.
A wrapper that narrows the value, such as `ui/checkbox` to a boolean, passes the details second.
Thus, a caller can refuse a change (`details.cancel()`) and tell a keyboard change from an agent change (`details.source`).

Check: the callback has the part's own type, and the primitive's story asserts `details`.

**A primitive's story proves its keyboard and ARIA contract.**
ADR 0171 makes the primitive stories the proof of UI SDK's behavior in our look.
Each primitive has a story file that names its [APG pattern](https://www.w3.org/WAI/ARIA/apg/patterns/).
Its play functions assert the keys, the name, the role and the state attributes of that pattern.
Its docs page follows the `storybook-components` skill, `rules/primitive-docs.md`: when to use it and when not, its parts, its states, dark mode and the keyboard.
`WITHOUT_STORY` and `WITHOUT_DOCS` in `scripts/check-primitive-stories.ts` list the primitives that do not meet this yet.

Check: `gate:stories` runs `scripts/check-primitive-stories.ts`. A new primitive without a story or a docs block fails it, and its lists only shrink.

**A story names the component that it shows.**
`meta.component` is the real component, so the docs page and the [Storybook manifest](https://storybook.js.org/docs/ai/best-practices) publish its props.
A developer and an agent then read one API.
`common/DataTableHeader` and `create-workspace/CreateWorkspaceSkeletons` name no component, although each shows real components.
A gallery that shows a cross-cutting rule, such as `keyboard-focus` or `motion`, names no component and says why in its meta.

Check: the docgen output lists each story file. An entry with no component is a gallery.

## Styling

Compose Tailwind utilities with `import { cn } from "cn"` directly. Do not add a local wrapper.
Prefer a semantic token from the `--color-*` block in `src/styles/theme-tokens.css` (shared with the
Chrome extension. Provider colors stay in `src/styles.css`) over a hard-coded value.
`text-muted-foreground`, `text-foreground`, `bg-background`, and `border-border` carry most of the tree.

Read that block rather than guessing a name.

**A state variant loses to any other variant on the same property.**
`src/styles/primitive-utilities.css` defines `data-open:`, `data-checked:`, `data-active:`, and their siblings as `:where()` selectors.
Thus, they add no specificity.
`dark:bg-input/20` or `hover:bg-muted` beats `data-checked:bg-primary` regardless of class order. Compound the state the way upstream does —
`dark:data-checked:bg-primary`, `hover:not-data-checked:bg-muted/50`.

**A `*.module.css` is only for what a utility cannot express.**
The modules cover `HephaestusMark`, the frame of `HephaestusFlame`, the landing scene, the fade of a streaming answer and `ToastHost.module.css`.
Each holds one or more of these:

- `@keyframes`.
- A generated `::before`.
- A `clip-path`.
- A grid whose descendants override their `grid-row` or `grid-column` at a breakpoint.
- The frame around `HephaestusFlame`, which its drawing code shares.
- Toast stack positions and exit motion, calculated from the UI SDK layout and swipe variables.

Anything that a utility can express stays a utility.
A module rule for one `letter-spacing` or `margin` is a utility in the wrong file.
It silently outranks the utility it duplicates.
Vite emits module CSS unlayered, while Tailwind sits in `@layer utilities`.

That inversion is the whole cost of the second system.
**Own a property in one place or the other, never both.**
If the module changes a margin at a breakpoint, that margin belongs to the module at every width.
It does not belong to `mt-8` at one width.

## Practice surfaces palette

The Practice profile, levels over it, and feedback cards share one 60-30-10 palette.

**60, grounds**: `bg-background`, `bg-card`, and `bg-sidebar`.
Nothing else paints a ground.

**30, structure**: `border` and `text-muted-foreground` carry lines, pills, rails, and secondary text.

**10, the accent**: ember marks only what should attract attention (§ Color).
Its tokens are not named `accent`, because shadcn already uses that name for hover surfaces.
Use at most one main button per surface.
The accent marks new content, the current selection or sort, and links on hover or focus.
On Practices across the workspace, it also marks the reader: the **You** bracket over a bar and the pin on a tile.

A link is plain text at rest, except a count that opens its list.
That count uses `InlineLink tone="count"`, with a faint `decoration-border` underline at rest.
Thus, a row of figures shows which ones open.

Status colors (`success`, `warning`, `destructive`) convey meaning, not accent.
They reach a surface only through the registries.
This includes their badges and icons, and the rings, meters, and pressed responses drawn from them.
Never use them as colored prose.

A card has the same ground in each state. A new card has an edge in `brand`.
A card that the work resolved has an edge in `success`.
`success` is the only status color that paints a surface.

The next step band inside a card is the card's call to action while the reader can still act on it.
On open feedback (`isOpenFeedback`: new and open), the band takes `highlight-wash` and an icon in `highlight`.
On a card that the work resolved, it takes the `success` wash.
On a marked or closed card, it keeps the neutral `bg-sidebar` ground and a muted icon.
The loading card does not know its state yet, so its band keeps the neutral ground.

## Drawer or route

A detail surface goes in a `DetailDrawerStack` level (`src/components/layout/detail-drawer/`) when
**all three** hold. Fail one and it is a route.

1. **Contextual** — the covered page is why the reader is here.
   The column left visible by the stack does useful work.
   At 320px, a drawer is full-width, so this criterion adds nothing there.
   It must be earned on the wide layout.
2. **Single-decision** — one primary action, reachable without hunting. A level with two competing
   primaries is two levels, or a page.
3. **Reversible** — either dismissal destroys nothing, or the level is **guarded**.

Length is not a criterion.
`DrawerBody` scrolls.
A form that is seven viewport-heights at 320px is seven viewport-heights on a page too.
The reader scrolls in either case.
The drawer keeps the entry's tree on screen during the scroll.

### Panel regions

A drawer level is three regions and nothing else: `DrawerHeader`, `DrawerBody`, `DrawerFooter`. Each
reaches both edges of the panel. Only `DrawerBody` scrolls.

- **A form's actions are the level's `DrawerFooter`.** Thus, the `<form>` is the level.
  It uses `flex
  min-h-0 flex-1 flex-col` and wraps its own `DrawerBody` and `DrawerFooter`.
  A sticky bar inside the body inherits that body's padding.
  It stops short of both edges and leaves dead space below it at the end of the scroll.
  Negative margins to cancel that padding create the same defect later.
- **The panel is the measure.** A `max-w-*` on the controls is a page-era convention. Inside a panel sized
  for the form it only strands the footer's buttons to the right of the fields. Cap *prose* instead,
  which is what `WorkspacePracticeDefinitionPreview` does.
- **The header content row has at most two columns.** The second is the title block.
  At 320px, a drawer fills the viewport.
  Dismiss, padding, and a leading chip already use 40% of it.
  Text, such as a badge, status, or provenance, goes *below* the title inside that block.
  The row wraps as a fallback.
  A third column is a design mistake, not a wrap case.

  A picture summary, such as a ring and its counts, can sit beside the title.
  It wraps below the title below `sm`.

### Guarded levels

A level whose kind is in the host's `guardedKinds` closes **straight to the URL, without the exit
animation** the other levels get. Both editor stacks use it: `GUARDED_LEVEL_KINDS` (workspace
practices) and `GUARDED_CURATED_LEVEL_KINDS` (instance catalog).

This behavior has one specific reason.
`useUnsavedChanges` blocks the *navigation* to ask about the draft.
An exit animation first would unmount the form while the prompt remains on screen.
If the reader refuses navigation, the level then stays shut while its URL still holds it open.

**A guarded level is not a level that refuses to be dismissed.**
Escape, a press on the page, a swipe, and its own controls all close it, like every other level.
Silently refusing a gesture looks like a broken drawer.
The reader has no way to learn that rule.

The prompt protects a draft.
It appears on all four paths, and on none when there is nothing to lose.

Related trap: `useBlocker`'s `shouldBlockFn` sees `routeId`/`pathname`/`search`, and every drawer
navigation on one surface shares a route. A guard written as `() => isDirty` will block navigations
that do **not** unmount the form, so "Discard changes" discards nothing.

Delete a page that becomes a level instead of redirecting it.
Before 1.0, an address that only the app links to is not a contract.
A redirect kept for a bookmark becomes a route that nobody can remove later.
An address that people share outside the app, such as a member's profile, keeps a `beforeLoad` redirect into the stack.
Links in the app open a level with `DetailStackLink`, or with `detailSearch(entry)` from another
route.

## Loading and errors

Choose by **region**, not by feel.

| The thing that is loading | Show |
|---|---|
| A region whose shape you know at author time — list, table, card grid, form, page body, drawer body | A skeleton mirroring that shape, inside the region's real container |
| A control the reader just activated — button, switch, row action, select | `pending` on `Button`, `Switch` or `SelectTrigger`. The label changes at once ("Saving…"): it confirms the press. The control shows its spinner only after a second. A toggle in a `ToggleGroup` takes `pending` too but keeps its label: its pressed state confirms the press. `hephaestus/no-spinner-in-button` refuses a spinner placed by hand. |
| Anything else under ~1s | Nothing. Gate it with `usePendingSpinner` (`@/lib/use-pending-spinner`), which wraps the owned [spinner state machine](src/lib/use-spin-delay.ts). Do not hand-roll the timer. Its state machine must be discrete, or the effect re-arms. |
| A whole route transition | The router's `pendingComponent`. It already delays 1000ms with a 500ms floor |

Below 1s a reader perceives the result as immediate and
[needs no feedback at all](https://www.nngroup.com/articles/response-times-3-important-limits/).
A state that appears and vanishes inside that window reads as a fault.
[Primer](https://primer.style/product/ui-patterns/loading/) shows nothing under one second.
[Carbon](https://carbondesignsystem.com/patterns/loading-pattern/#skeleton-states) puts a skeleton only on the first load of a container or data region.
It never puts one on a toast, a menu, a dialog or a loader.

**Never** use these patterns:

- A bare centred spinner that stands in for a region.
- `min-h-*` on a loading wrapper. It guarantees the jump the skeleton exists to prevent.
  Take a row count from the caller instead. See `PracticeSkeletons.tsx`.
- `role="status"` on a container that mounts with its text already inside.
  [ARIA22](https://www.w3.org/WAI/WCAG22/Techniques/aria/ARIA22) needs the role to exist *before* the message.
  Render the message conditionally inside an `AlertRegion` instead. An `Alert` is `role="alert"` only when it is urgent: a `destructive` one, or one that reports a failed request whatever its tone (`QueryErrorAlert` passes `urgent`). Inside an `AlertRegion`, the region speaks for it.
- `role` or `aria-label` on a `<Spinner>` inside a control.
  A live region corrupts the button's own accessible name.

A spinner standing alone for a region opts in with those same plain attributes.
`Spinner` hides itself only when neither is present.

## Motion

**Every animation has a job**: feedback, spatial context, or a state change.
If an animation has no job, remove it.

**Frequency decides motion.**
An action that a person repeats many times a day, or starts from the keyboard, gets no animation.
A select, a combobox and a submenu open at once, because a person goes through them many times in one task.

A popup that the keyboard opened or that Escape closed shows and hides at once.
UI SDK says where a change came from in `details.source`.
`useInstantOpenChange` (`src/components/ui/popup-motion.tsx`) turns a keyboard open or an Escape close into `data-instant` on the content.
`POPUP_MOTION` holds `data-instant:transition-none`.

**Durations go by size, and all are less than 300ms:**

| Element | Duration |
| --- | --- |
| Button press | 100–160ms |
| Tooltip | 125–200ms |
| Dropdown menu or popover | 150–250ms |
| Drawer or side panel | 280ms in, 200ms out |

A drawer enters in more time than it exits. Enter is the reader orienting. Exit is getting out of
the way ([Material](https://m2.material.io/design/motion/speed.html): 225/195 and "transitions that
exceed 400ms may feel too slow"). Split the curve by direction: decelerate in
(`cubic-bezier(0.05,0.7,0.1,1)`), standard out (`cubic-bezier(0.2,0,0.38,0.9)`). In Tailwind classes they are `ease-enter` and `ease-exit`. A dismissible side
panel takes standard out, not accelerate — it can come back.

**Never use `ease-in` for UI.** It starts slowly, so the response seems late.

**A popup enters from `scale(0.95)`, never from `scale(0)`.**
A popover, a menu or a tooltip scales from its trigger: `origin-(--transform-origin)`.
A button scales to 0.97 while it is pressed (`:active`).

**A popup moves by transitions on UI SDK's own states, not by keyframes.**
It transitions from `data-starting-style` as it opens and to `data-ending-style` as it closes.
`src/components/ui/popup-motion.tsx` holds these classes: `POPUP_MOTION` for a positioned popup, `DIALOG_MOTION` for a dialog.
A dialog that the keyboard summons, such as the command palette, takes `motion="none"` on `DialogContent`.

**A hover effect needs a pointer that can hover.**
`src/styles.css` redefines `hover:` to `@media (hover: hover) and (pointer: fine)`. Write the plain `hover:` variant.
`no-hover:` is its exact complement, for what a hover would otherwise reveal.

**The first tooltip waits 600ms before it opens. An adjacent tooltip opens at once, with no animation.**
UI SDK groups every tooltip without a provider, and 600ms is its default first delay.
Do not change the delay at a call site.

Under `prefers-reduced-motion`, remove what triggers symptoms and keep what carries meaning.
Do not scale or travel the width of the viewport. Keep the fade so the arrival is still legible. Scope it
(`motion-reduce:` or `motion-safe:` / a media block on the component). Never `* { transition: none }`.

**Only `transform`, `opacity` and `filter` may appear in a `transition-*` on an overlay.**
Anything resolving to `width`/`height`/inset must be constant, or scoped to the axis where it is constant.
A survivor's geometry must never depend on the element that is leaving.

**The Storybook suite runs under `prefers-reduced-motion: reduce`** — the `storybook` project in `vite.config.ts`
sets it on the Playwright context so play functions are deterministic. Every `motion-reduce:` rule is therefore the branch under test.
No story can assert travel distance, an easing curve or a peek width.
Reduced motion zeroes those values.

Pin a motion regression on something reduced motion leaves alone.
Examples include the presence of `data-starting-style`, an attribute's sequence over frames, or the class list itself.

**A popup that mounts already open never animates in, and takes no focus.**
UI SDK shows it at rest, with no `data-starting-style` frame, and moves no focus into it.
A drawer level mounted by URL state hits this.
So does a popup that a press elsewhere mounts open, such as Get started from the account menu.

Mount it closed and open it one layout effect later.
`useArrived` (`src/components/layout/detail-drawer/use-arrived.ts`) does this and explains why.

## Status vocabularies

Every enum a practice surface renders goes in `components/practice-vocabulary/`, or in the one area that uses it, next to its user.
It is a `StatusDefs` and renders through `StatusBadge`. The icon is required and unique within its enum because badge variants
collapse, and colour alone fails WCAG 2.2 SC 1.4.1. **Nothing else may hold words, a colour or an icon for an enum value**.
A bare `<Badge>` next to a registry badge reads as the same family.
Thus, a *setting* becomes indistinguishable from a *provenance state*.

A registry entry that would be identical for every value is not information. Say what to do about it
in a sentence instead.

A server value that this build does not recognize uses `definitionFor` and a neutral unknown state.
Keep its meaning unknown instead of choosing a known status as a fallback.

## Field orientation

`Field` ships three orientations and the choice is about **the control's width**, not about taste:

| Control | Orientation |
|---|---|
| Switch, checkbox, radio — a fixed ~32px box | `horizontal`. It fits beside its label at 320px. |
| Select, input, anything with a `w-*` — a real column | `responsive`, inside a `FieldGroup`, and size it `w-full @md/field-group:w-56` |
| Textarea, editor, anything full-bleed | the default vertical |

`responsive` reads `@md/field-group`, and **only `FieldGroup` opens that container**.
A `responsive` field with no `FieldGroup` ancestor is stacked at every width.
This looks fine on a phone and wrong on a desktop. A `horizontal` field with a 14rem control is the opposite mistake: at 320px it leaves
the label about 60px and the row squashes.

Fixed widths on a control inside a responsive field must be breakpoint-scoped for the same reason —
`w-56` alone cannot stack.

## Docs links

A docs link answers the question that a reader has at that point.
Examples are a step outside Hephaestus, a concept that an empty state needs, and the fix for an error.
It supports the sentence beside it and does not replace it. If the fix fits in the UI, put it in the UI.

- **Where.** In a setup step that the reader finishes somewhere else, or in the description of an admin section.
  Also below the action of an empty state, or next to the error that it fixes.
  Use at most one docs link for each section or state.
- **Where not.** Not in the app chrome, not on each settings row, and not on a member's feedback.
  Feedback explains itself, and its practice carries its own practice guide.
- **Words.** The link text names what the reader finds there, such as "Connect Slack" or "Read the upgrade guide".
  Never use "Learn more" or "here" alone ([NN/g](https://www.nngroup.com/articles/learn-more-links/), WCAG 2.2 SC 2.4.4).
- **A new tab, always.** This is a deliberate trade-off.
  [NN/g](https://www.nngroup.com/articles/new-browser-windows-and-tabs/) and [GOV.UK](https://design-system.service.gov.uk/styles/links/) default to the same tab.
  NN/g also notes that new tabs are hard for blind and low-vision readers.
  Both make an exception for a page that the reader needs to finish a task.
  GOV.UK also makes one for a form that would lose its input.
  A docs link sits in a setup step, a form, or an admin section that the reader comes back to.
  All other external links in the app also open a new tab.
  One rule stays predictable, also next to an error or in an empty state.
- **Say so twice.** The outbound icon is the visual warning.
  The words "(opens in a new tab)" are the spoken warning, as [G201](https://www.w3.org/WAI/WCAG22/Techniques/general/G201) asks.
  GOV.UK and Carbon put no icon on an inline link. We keep it, because it is the only visual warning.
  The accessible name starts with the visible words.
- **Underlined at rest.** A link on a practice surface is plain text at rest. A docs link is underlined, because it sits in muted text.
  There, its colour alone does not mark it (WCAG 2.2 SC 1.4.1).

`DocLink` (`src/components/common/DocLink.tsx`) does all of this.
It takes an entry of `src/lib/doc-targets.ts`, never an address (`hephaestus/no-raw-docs-url`).
The docs build fails when an entry's page or heading is missing (`scripts/check-doc-targets.ts`).
`src/lib/docs-url.ts` picks the docs site: a release reads the site root, which serves the latest release, and any other build reads `next/`.

## Evolving the system

Improve one readable composition at a time. Start from the actual screen and its existing Storybook owner. A new token, variant or shared recipe needs a named product constraint that the current system cannot express. Keep brand inspiration separate from that constraint.

Engineering, accessibility and verification requirements remain in `AGENTS.md` and its linked skills. Storybook is the living reference for how the real components compose. A second showcase route is unnecessary while those owners cover the need.

### Behavior layer

UI SDK (`@ui-sdk/react` on `@ui-sdk/core`) supplies the behavior of every primitive in `src/components/ui/`: keyboard, focus, ARIA, open state and dismissal ([ADR 0171](../docs/decisions/0171-ui-sdk-replaces-base-ui.md)).
Hephaestus owns the tokens and the product look.
The overlays (dialog, alert dialog, sheet, drawer, popover, hover card, tooltip, menu, select and combobox) render in place, on the browser's top layer.
A modal overlay makes the rest of the page `inert`, out of reach of the pointer, the keyboard and assistive technology.
Testing Library's role queries still find inert content, so a test scopes its queries to the open overlay.

A confirmed request keeps the reader's focus on the page:

- While the request runs, its control takes `pending`, not `disabled`. Chrome moves focus off a disabled button, to the page. `hephaestus/confirm-keeps-focus` refuses an `AlertDialogAction` that puts its request in `disabled`.
- When a dialog closes after its trigger left, UI SDK returns focus to the trigger's neighbour.
- A control can leave while it has focus, or its open dialog can unmount with it. Then `useFocusOnLeave` (`@/components/common/use-focus-on-leave`) sends focus to a heading with `tabIndex={-1}`. Name the heading where the reader acts next. Reset in `FilterToolbar` sends focus to the toolbar.
- A drawer level can remove the row that opened it. Then `removedFocusId` of `DetailDrawerStack` names the heading that takes focus.

A primitive has UI SDK's shape, the same shape that the docs in `node_modules/@ui-sdk/react/docs/` describe:

- **A root and its parts.** `Tabs`, `TabsList`, `TabsTab`, `TabsPanel`. One part per element, nested as the component page's Composition shows. Do not flatten parts into props.
- **`render` changes the element.** A `Button` that navigates is `<Button render={<Link to="…" />}>`. There is no `as`, `asChild` or `nativeButton` prop.
- **State is data.** A part writes its state as attributes (`data-open`, `data-pressed`, `data-selected`, `data-highlighted`, `data-disabled`) and CSS variables (`--anchor-width`, `--accordion-panel-height`). Style it with Tailwind data variants (`data-pressed:bg-muted`) or with `className` as a function of state. Never mirror state into a React prop to pick a class.
- **Changes come with details.** `onValueChange(value, details)` gives `details.reason`, `details.source` (`keyboard`, `mouse`, `agent`…) and `details.cancel()`. Pass them through. Do not flatten a callback to a boolean.
- **A component that UI SDK does not ship is a primitive.** Write it with `definePrimitive` and render it with `createParts` from `@ui-sdk/react/primitive`. Do not hand-roll `role="toolbar"`, `"listbox"`, `"tree"`, `"radiogroup"` or `"dialog"` in markup.

`src/styles.css` imports `@ui-sdk/core/layer.css` first, so our styles win over the CSS that UI SDK adds.
Our tokens and classes style every part, and they own the base look (ADR 0171, update of 2026-12-15).
`@ui-sdk/core/web.css` is an optional trial. ADR 0171 names what the trial compares before the webapp adopts it.

- A part keeps its own `role`, `data-slot` and state attributes over a prop. To give the element another role, pass it on the element in `render`. Never select on a slot name that a part overwrites.
- A boolean state attribute has no value. Tailwind's `data-selected:` matches it.
- Before you use a component, search the [UI SDK issues](https://github.com/vercel-labs/ui/issues) for its name.

Never import `@ui-sdk/*/agent` outside `src/lib/page-tools/`. That module is the one bridge with the one `allow` (ADR 0170 decision 1), and ADR 0170 also decides the `data-agent-*` marks.
Never import `@ui-sdk/web`: its web components have no JSX types.
Never import `web.css` from a script: Tailwind's base would reset it.
`no-restricted-imports` in `.oxlintrc.json` refuses all three, and allows the agent entry only in `src/lib/page-tools/`.

Pin `@ui-sdk/react` and `@ui-sdk/core` to one exact version that the release age in `pnpm-workspace.yaml` accepts.
Take the version from the npm registry, not from the UI SDK website.
