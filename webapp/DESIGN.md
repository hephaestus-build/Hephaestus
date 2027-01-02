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

Use [page labels](src/domain/navigation/navigation-labels.ts) for the same destination in the sidebar, search, and the page title.
Keep command IDs stable. Add other search terms to the command’s keywords.
If two consoles have the same page name, show the scope where the reader cannot see the console heading.
Use a description for a consequence, a permission, or a next step that the label cannot explain.
Omit instructions that repeat the label.

**1. The work comes first.**
Feedback, its evidence, and the next step get the space and the attention.
Chrome, brand, and decoration step back. § Practice surfaces palette owns the accent.

- Do: offer Ask from this page in Search on workspace pages where the person can ask Hephaestus.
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
| Colors, light/dark roles, shadows, radius and the system font | `src/styles/theme-tokens.css` |
| The monospace font and integration palettes | `src/styles.css` |
| Control geometry and semantic variants | `src/components/ui/` |
| Brand artwork | `../docs/contributor/brand-assets.mdx` |
| Product language | `../docs/contributor/practice-feedback-language.mdx` |

These owners define the values. A CLI fallback preset or an external design reference does not replace them.

### Hephaestus, the figure

Hephaestus is one figure: a calm flame with two eyes. Use its components for the mark and the living figure. Use the controls of the living figure to change its expression and pose.

| Place | Component |
| --- | --- |
| The product name, the conversation title, an answer, a notice | `HephaestusMark`, 14 to 64 pixels. It is still. |
| The entry in the navigation menu | A line icon like its neighbors. A dot marks an unread answer. |
| Hephaestus works on an answer | `HephaestusMark` with `state="working"`. It moves for about three seconds and rests again. |
| A public page introduces Hephaestus | `HephaestusFlame`, one time on the page. The page gives a button that pauses it. |
| An admin table, an admin setting, a chart | No figure. A kind of model takes a Lucide icon. |

The figure brings its own color, so it stands on `background`, `card` or `muted` in both color modes.

### Color

The palette has neutral surfaces, near-black ink and one accent, ember.
The extension and the docs import the same tokens.

Choose a token by its job. A theme can change the value while the job stays the same.
See [Carbon on roles and themes](https://carbondesignsystem.com/elements/color/overview/) and [Radix on separate steps for surfaces, controls and text](https://www.radix-ui.com/colors/docs/palette-composition/understanding-the-scale).

Use ember for the main action, the current choice, keyboard focus and the voice of Hephaestus.
Keep structure, quiet actions and routine progress neutral.

| Role | Token | Use |
| --- | --- | --- |
| Ground | `background`, `card`, `popover`, `sidebar` | Each surface. A dark layer is lighter than the layer below it. |
| Ink | `foreground`, `muted-foreground` | Text, icons and secondary information. |
| Action | `primary`, `primary-foreground`, `primary-hover` | The main button and checked controls. |
| Secondary action | `secondary`, `secondary-foreground`, `secondary-hover` | A quiet action beside the main one. |
| Destructive action | `destructive-fill`, `destructive-foreground`, `destructive-hover` | The button that confirms a deletion or other destructive change. |
| Focus | `ring`, `focus-halo` | The place where the next key acts. |
| Ember, no words | `brand` | An edge, a dot, or a bar, such as the bar of the selected row. Never text. |
| Ember, words | `highlight` | A link on hover or focus, a count badge, a small icon. |
| Warm paper | `warm`, `highlight-wash` | The next step, the active step, and the row of the latest review. |
| Marked | `marked` | The card that a link opened, for a moment, and selected text. |
| Status | `success`, `warning`, `destructive` | A state, always with its icon and its words. |
| Data | `chart-1` through `chart-5` | Marks for distinct series. Label the series in the chart or its legend. |

- Give one action in a group a solid fill. Use the paired text color. It changes from light to dark when the theme changes.
- Keep an invalid field's error on its edge and in its message. Give the focused field one outer ring. A filled button needs a gap between its fill and its ring.
- Use green for success, amber for a warning and red for an error. Pair each with an icon and words so readers can tell the states apart without color.
- Use `destructive` for error text. The brighter `destructive-fill` in light mode needs a white label and can lose contrast as text on a tinted row.

In [OKLCH](https://www.w3.org/TR/css-color-4/#ok-lab), set lightness for the contrast a role needs, then check chroma and hue in sRGB.
Use a deeper orange under white words in light mode. On dark surfaces, use a lighter orange with dark words.
Keep the gray surfaces neutral so orange stays distinct at low brightness. Compare both themes with the same content.
[WCAG on the use of color](https://www.w3.org/WAI/WCAG22/Understanding/use-of-color.html) explains when a second cue is necessary.

### Shape and depth

Use the 4 px spacing scale. Start with 8 px between related controls and 16 px between groups.
Align labels and values along the same edge. Give a change of topic more space than a change of field.
See [Apple's layout guidance](https://developer.apple.com/design/human-interface-guidelines/layout).

- Start with a 36 px field and a 36 px button beside it. Use `rounded-md` on both. Let the button grow when its label wraps.
- Use `field-surface` once around the value and its actions. It uses a uniform `control-edge` border and `shadow-xs`. The lighter `input` border is for a surface that takes no text. The shadow and the corner follow [Vega](https://github.com/shadcn-ui/ui/blob/7d685c2bd1f478c9227ccf762c5724d98d15bbcd/apps/v4/registry/styles/style-vega.css).
  Keep a visible label.
- A checkbox or radio needs its whole outline. Keep `control-edge` around the shape.
- Use a solid fill on the main button. Give an outline button a small exterior shadow that disappears on press.
- Give a card one border. A linked card changes its fill on hover and shows a ring on keyboard focus. Keep fixed surfaces free of shadows.
- Use `shadow-lg` for a floating menu, popover or toast. A centered dialog has a scrim. In dark mode, lift the surface color as well.

`gate:components` checks text, status badges, chart marks, the control edge and the focus ring on the page, a card and a popover in both color modes.
It also checks `foreground`, `muted-foreground` and `highlight` on the gray fills and on the tint of the step where a reader started.

### Phone and touch

The parts do this. A page adds none of it.

- Width decides the layout. The pointer decides the size.
- `pointer-coarse` gives a finger a target of 44 px. `pointer-fine` gives a mouse 14 px text in a field.
- A short question stands on the bottom edge of a phone. A dialog with a `DialogForm` takes the whole screen, because the keyboard covers the bottom edge.
- A layer at an edge of the screen adds `--safe-top`, `--safe-right`, `--safe-bottom` or `--safe-left` to its padding.
- A control that hover reveals is always visible with `no-hover:`.
- A list in a layer takes `overscroll-contain`. A list in a page does not, so the page scrolls on at its end.
- Forced colors remove fills and shadows. A state that only a fill shows also needs a border there.
- Back closes a layer that has its own address. Another layer adds no step to the history.

### Headings and text

Use the system font for headings and interface text. Use monospace for code.
Only the Hephaestus wordmark uses the Funnel Display subset in `font-wordmark`.
The `type-display` utility sets weight, tracking and line breaks in the body font.
A text size brings its own line height, so never add `leading-snug` or `leading-relaxed`.
A gray fill is `bg-muted` or `bg-muted/50`, and text takes no opacity.

`PageHeader` uses `text-xl` below 36 rem of available header width and `text-2xl` from 36 rem.
`DrawerTitle size="lg"` uses `text-lg` below 28 rem of header width and `text-xl` from 28 rem.

Use `Section size="lg"` for a major section of a long page. Use the default size for an admin section.
Use `size="sm"` for a subsection and `size="label"` for a short label above related facts.
Set the heading level by the outline, independently of its size.

### Layers

Start with the task that the person wants to complete.
Keep its code in the part that owns the task.
For example, both consoles can show an audit table. It still belongs in `src/modules/accounts/audit/`.

| Folder under `src/` | What belongs here |
| --- | --- |
| `api/`, `lib/`, `runtime/` | The generated client, generic helpers and hooks, the session and the query client |
| `components/ui/` | One control or surface with UI SDK behavior and our visual style |
| `components/patterns/`, `components/icons/` | Shared interactions, such as where focus goes after a filter clears, and generic icons |
| `domain/<subject>/` | A product name, link or view with one owner and at least two independent callers |
| `integrations/<tool>/` | Native names, marks, previews, citations and connection controls for one tool |
| `modules/<module>/<part>/` | The views, data hooks, cache rules, permissions and actions for one task |
| `site/` | Public pages |
| `app/`, `routes/` | Startup, the shell, URL state, access checks and pages that combine modules |

Use the [module and part names](../architecture/modules.tsv) for new code in `src/modules/`.
[ADR 0208](../docs/decisions/0208-the-web-app-groups-code-by-module-and-part.md) gives the import rules.
Keep the sidebar, shortcuts and command palette in `app/shell/`.
Use the shared navigation terms in `domain/navigation/` for the same destination in different places.

Use a primitive directly if a wrapper would only rename props or hide a single child.
Fix a generic problem in the primitive so that all callers get the correction.
A pattern can coordinate controls. Keep product terms and generated API types out of shared controls and patterns.
For example, a tab rail can select a tab. Its caller supplies the name of the Review page.

A part owns its queries, mutations and local state.
A route checks access, preloads data and calls the hooks of each part.
When several parts share a page, the route chooses the page state.
For example, the route can show one error if two reads fail.
The page view takes data and callbacks as props. Its story needs no network.

Use the reference on the item to select the tool that displays it.
Two connections can use the same work number.
Keep the contract in `domain/integrations/contract/`.
Use the lookup for the task in `domain/integrations/`. Load artwork and previews on demand.

The folders `github`, `gitlab`, `slack`, `figma` and `outline` in `src/integrations/` each hold a complete library of the tool's parts, in the look and the names of the tool.
A part there needs a story, not a page that draws it.
Delete a part only if it is a duplicate or shows the tool wrongly, and give that reason in the commit.
Each of these folders also names, in `declaration/context.ts`, the relations and events that have no common type, and the tool's word for a common one.
`src/domain/items/context/` draws them in one way for every tool: what a piece of work is connected to, what happened to it, and who takes part.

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

  Choose the behavior that matches the task.

  - Use `CurrentList` to mark the record in view or the current step. The links and buttons in each item keep their tab stops.
    Use `RadioGroup` for a choice and `Tabs` to switch between views.
  - Use `Collapsible` when a button shows or hides details. Use a form to submit on Enter.
  - Use `useShellShortcut` for app shortcuts and `useFocusedShortcut` for a shortcut that belongs to a panel or form.
  - Set `finalFocus` on a menu when an action moves its trigger. Use `keepFocus` when a later update can move the same control again.
    Use `useFocusOnLeave` when a control disappears and focus needs a new destination. Keep the target stable across renders.

  The `hephaestus/owned-interaction` lint rule rejects custom keyboard handlers, direct focus calls, widget roles and ARIA state in application code.
  Use the props on the UI SDK part. Use native links for navigation to a field or section.
  For an interaction that UI SDK does not provide, define the behavior in a primitive. Its slots own the ARIA state.

- **A color role that a component restates for dark mode is a missing token or variant.**
  Use the theme's `highlight-wash` and `success-wash` roles for tinted surfaces.
  Use a primitive variant for pressed controls.
  An image that inverts (`dark:invert`) restates no role.
  Check: a review question. "Does a `dark:` class outside `ui/` restate a color role?"

## Reading data

A table should let someone identify a row, interpret a figure, and inspect the associated work. Identity deserves readable space at a narrow width. A pinned name must still leave room to discover the scrolling figures. A truncated visible name retains its full accessible label.

Visible headers name visual data. Icons and color support those names. They should not require someone to guess what a figure represents. Zero, unknown, stale data and an empty result mean different things. Their existing domain display owners preserve those meanings.

Use the available page width for data and the existing prose measure for explanation. Group controls near what they affect. On a small screen, the primary content should follow the minimum explanation needed to interpret it. Compress spacing before removing meaning.

### Counts by day

The server counts by UTC day. A page with counts by day says `Days are in UTC.` one time, beside its period (`UTC_DAYS_NOTE`).
A chart names UTC only for the day that the pointer is on, and a table names it in its head.
Do not write UTC on an axis or under each chart.

### Rows and their actions

A row opens its record. Put each other action of the row into one menu at the end of the row.
A row that opens nothing and has one or two actions shows them as buttons with words, such as Edit and Delete on a note (`PersonalNotes`).
`RecordRowActions` is the example: each item has a title and one sentence that says what the action does.
Do not use a row of icon buttons: an icon alone does not say what changes.

Derive the `id` of the menu button from the record, so that focus can return to it after the list draws the row again.
Keep an action that the reader cannot use now in the menu, and say the reason.
Put the reason outside the disabled item and link it with `aria-describedby`: a disabled item fades as a whole, and its reason must stay readable.

An `ItemReference` measures its own width. Give its column a width that grows with the table (`WORK_COLUMN`).
A fixed width presses the column of the record itself to its longest word.

### An empty list

An empty list says which reason it has and what the reader can do.
The search, a filter, a team without people, and a workspace without data are different reasons, and each has its own words (`NoPeople` in `PeopleDirectory.tsx`).

Say only what the read proves.
If the server leaves out a record that the reader cannot see, do not say that the record does not exist or was removed.
Say that it is not there or that the reader cannot see it.
A list that could not be read shows its error and never the empty text.

## Composition owners

| Need | Existing recipe |
| --- | --- |
| Standard page | `StandardPageSurface`, `PageLayout`, `PageHeader`, `Section` in `src/components/patterns/page/` |
| A long page | `SettingsSections` for responsive section links. Use `SectionIndex` for a custom arrangement. |
| Feedback cards that take an answer | `FeedbackCardList`. It owns the sentence that says who reads an answer, above the first card. Do not put the cards in a list of your own. |
| Search | `SearchInput` in `ui/input-group`. Add `FilterToolbar` when Clear must remove several filters and return focus. |
| Data | `DescriptionList` for one record. `Table` for rows, `TableHead` for sort controls and `TableSkeleton` for placeholders. `DataTableHeader` and `DataTableCells` bind a TanStack table. |
| Growing list | Use `LoadMore` after the rows. Set `loadOnPress` if automatic paging would push later content out of reach. |
| Result pages | `Pagination` shows numbered pages, steps and gaps. Convert a zero-based index to a page number at the call site. Use `getHref` for links and `renderLink` for client-side routing. |
| Empty result | `EmptyState` for a title, optional icon and action. Compose `Empty` for a custom illustration or first-run guidance. |
| Confirm a change | `ConfirmDialog` when the parent reports the outcome. Use `ConfirmDialogContent` inside a trigger-owned dialog. Compose `AlertDialog` when a failed request must keep a draft open. |
| Links | `InlineLink` for prose and in-place actions. `DocLink` chooses the guide for the installed release. |
| Empty, error and pending regions | § Loading and errors |
| Contextual levels | § Drawer or route and § Panel regions |
| Practice surface emphasis | § Practice surfaces palette |
| Observable component states | Existing feature stories and `design-system-axes.stories.tsx` |

The standard route supplies `StandardPageSurface` once. It sets the outer margins to 16, 24 or 32 px as the window grows.
In a fullscreen story, use `withStandardPage` to supply the same margins.
A fullscreen conversation owns its scroll area and uses `PAGE_GUTTERS` for its header.

Start a standard page with `PageLayout`. Keep the same width while it loads, after a failed request and after a retry.
Use the default width for lists, `focused` for an editor, `reading` for prose and `narrow` for one decision.
Put `PageHeader` first. The page leaves 24 px between regions and 32 px when the available width reaches 48 rem.
Use `back` for the return path, `status` for the state beside the title and `actions` for controls that apply to the page.

Leave out Back on destinations in the sidebar and the account menu.
Use `PageBack` on a detail page when the reader can return to a list or to the page that opened the detail.
Supply a named parent for a direct visit. Keep the saved filters when a link identifies a return page.
Use `PageBackLink` with a router link when the destination stays the same regardless of history.

A sidebar entry that has two or more pages with a `tab` shows them as tabs under the name of the entry.
`PageSectionContainer` gives the name and the tabs to `PageHeader` through `PageSectionContext`.
Show the tabs on each of these pages, so that the reader can go in both directions.
A page that sets its own `PageSectionContext` passes the tabs on, as `ConversationTopLine.tsx` and `-WorkHead.tsx` do.
A page that another page opens has Back and no tabs (`my-reviews.tsx`).
A reader who can open only one page of the entry sees no tabs.

Tabs choose what the reader sees. The `ViewManageSwitch` chooses what the reader does.
Use it where some readers only read a thing and other readers also manage it, such as People.
**View** is the page that each member gets, and the sidebar of a member always opens it. **Manage** is a page with its own address.

The switch is at the end of the title line on the two pages.
It replaces a button to the Manage page, and Back on that page.
Do not use the two-part form in a page header for a different choice.

Add the pair of pages to `MANAGED` in `-PageSectionContainer.tsx`. The switch shows only when the entry of the reader has the two pages.
A Manage page keeps the tabs of its View page, and the tab of that page stays marked, as on the plans of Mentoring.
Thus, a reader who cannot manage sees no switch, and an instance admin who is not a member gets the Manage page without one.
The other page keeps the part of the address that the two pages share, such as the search text.

On a Manage page, a tab that has a Manage page of its own leads to that page, as in Learning.
Thus, an admin stays under Manage from list to list.

For a long settings page, pass the available sections to `SettingsSections` in reading order.
Keep each section ID stable so links still work after sign-in. Use `cards` when the sections have their own borders.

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
| Contrast of each color role, in light and dark | `src/styles/theme-tokens.css` | `gate:components` runs `scripts/check-theme-tokens.ts` with a minimum of 4.5:1 for text and 3:1 for chart marks, control edges and the ring |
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

Pass one `PanelState` per region. Its ready state holds the data.
Use `LoadState` if the component needs the read status and receives the data separately.
Use `retainedRead` for lists that can show previous results during a temporary outage.
If the server refuses access, hide those results.

A skeleton can take `loading` alone. Pass the read state to any component that can show a read failure or retry it.
The `no-flat-query-props` lint rule checks pattern and product props.

Keep a save failure separate so the form stays available.
For actions that exclude each other, pass the active operation and the record it applies to.
A catalog decision applies to one practice and one revision.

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

Add one working example in `src/stories/PrimitivePreviews.tsx` or its imports.
The Library links to each docs page. Foundations shows how the tokens work together.
Use the form in Foundations to compare the same form before a save, during the request and after a failure.
Keep the draft through each transition.

`gate:stories` compares the task groups with the files in `src/components/ui` and checks each story file and docs block.
`PrimitiveCatalog.test.tsx` checks that each entry renders an example and a docs link.
Follow [Storybook's interaction testing guide](https://storybook.js.org/docs/writing-tests/interaction-testing) to check the outcome of an action, including how to undo it.

**A story names the component that it shows.**
`meta.component` is the real component, so the docs page and the [Storybook manifest](https://storybook.js.org/docs/ai/best-practices) publish its props.
A developer and an agent then read one API.
`patterns/results/DataTableHeader` and `create-workspace/CreateWorkspaceSkeletons` name no component, although each shows real components.
A gallery that shows a cross-cutting rule, such as `keyboard-focus` or `motion`, names no component and says why in its meta.

Check: the docgen output lists each story file. An entry with no component is a gallery.

### Find a story

| Start with | What to look for |
| --- | --- |
| Foundations | [How to build here](src/components/design-system/Start.mdx), Library, [Workflows](src/components/design-system/Workflows.mdx), brand assets and icons |
| UI | One control or surface |
| Patterns | An interaction that several features share |
| Domain | A shared product concept, such as a person or a Review |
| Integrations | The controls, marks and views of one tool |
| Modules | Pages, panels and dialogs by module and part |
| Site | Public pages |
| App | The application shell, sidebar and commands |

In Library, search by name, export or review ID. Select **Compare themes** to see a light and dark example together.
Keep the review ID when you rename or move a component.

In Workflows, **Tasks** links to specific states for a member, a workspace admin or an instance admin.
**Reuse** connects a primitive to a pattern and a product example. **Modules** lists entry points.
On a component docs page, **Built with** and **Used by** follow direct imports between documented modules at Storybook startup.
They omit indirect uses, type imports, routes and modules without their own stories.

Put a shared pattern in `src/components/patterns/<task>/`. The directory sets its Storybook group.
Keep shared practice terms in `src/domain/learning/` and feedback views in `src/domain/feedback/`.
Add a task name in [story-groups.ts](src/stories/story-groups.ts) only when a new directory needs one.
Restart Storybook after you move a shared file or change its task.

Keep a page with the parts it uses. Add the `page` tag to a product story that presents the main view of a route and `drawer-level` to a detail level.
These [Storybook filters](https://storybook.js.org/docs/writing-stories/tags) let a reader inspect one kind across all modules.
A route can compose a screen without a page component. Test access and URL changes at the route.

Storybook derives the group from the path. Keep fixtures and stories beside their owner.

### Review a change to the library

Test the following tasks with the sidebar closed first, then with search off.
Each row needs evidence. Fix a failed task before adding another copy of a component.

| Question | Pass condition | Basis |
| --- | --- | --- |
| Can a reader find the control? | Search by name and browse by task. Both paths lead to one set of examples. | [Storybook hierarchy](https://storybook.js.org/docs/writing-stories/naming-components-and-hierarchy) |
| Can a reader choose what to reuse? | Show the rule the pattern adds and one real caller. A change to the primitive reaches that caller. | [GOV.UK patterns](https://design-system.service.gov.uk/patterns/) and [Carbon patterns](https://carbondesignsystem.com/patterns/overview/) |
| Can a reader see the whole task? | Start with the page, open the relevant part and follow the outcome. Keep steps that cross modules in Workflows. | [Atomic design](https://atomicdesign.bradfrost.com/chapter-2/) and [Storybook pages](https://storybook.js.org/docs/writing-stories/build-pages-with-storybook) |
| Can each role act? | Try the same action as an allowed and a denied user. Keep names and icons consistent across pages. | [WCAG consistent identification](https://www.w3.org/WAI/WCAG22/Understanding/consistent-identification.html) |
| Can the reader recover? | Exercise loading, empty, stale and error states that the API permits. Retry, cancel and check focus after dismissal. Test the narrow view and both themes. | [Storybook interaction tests](https://storybook.js.org/docs/writing-tests/interaction-testing) |

For a navigation study, give people the task without the name of its menu. Record the first choice, wrong turns and outcome.
[Tree testing](https://www.nngroup.com/articles/tree-testing/) measures whether people can find it. Automated checks only verify the paths and the interaction.

### Write a story
[Foundations](src/components/design-system/Basics.mdx) and [Library](src/components/design-system/Library.mdx) use [MDX](https://storybook.js.org/docs/writing-docs/mdx) to show tested stories at the available width.
Search the library by task, name or exported part. For example, `SearchInput` opens under Input Group.
Put each new primitive in [one task group](src/stories/primitive-groups.ts).

Give a standalone controlled dialog a caller. Use `renderDialog` for `open` and `onOpenChange`.
Use `DialogExample` for a selected record. Dismissal clears the selection. Test reopening after dismissal.
When the caller refuses a change, call `details.cancel()` in the UI SDK callback.

Storybook publishes each story in the sidebar and Autodocs. The preview sets the `autodocs` tag once.
The index check compares the story files on disk with the published index.
It requires the `dev`, `autodocs` and `test` tags and a Docs page for each story.
Keep keyboard, dark and narrow examples beside the interaction they cover.

Scroll through examples or use **Jump to example**. **All props** lists the component and its parts.
**Run in Canvas** runs the interaction at the story's viewport. **Open in Canvas** opens a story without an interaction test.
The examples in Docs start before the test runs so a reader can try each step.

Put the most useful interactive example first. Its **Controls** open below the preview when it has editable args.
Pass the args to the component.

Docs infers controls from scalar args. Use `argTypes` for text labels, bounded ranges and options.
Use `parameters.controls.include` only when the example uses a subset of those args.
A render function without parameters has no live controls in Docs.

For a second interaction with the same starting state, add a story with only a `play` function.
Docs puts its name, description and **Run in Canvas** link beside the shared preview.
A story with its own args, render function, decorator, theme or viewport gets a separate preview.

Give a comparison one control that changes all samples, such as the size of each toggle.
Keep actions, JSX and controllers in the props reference. Use separate examples for states that need different data.
A static guide needs no invented props.

Inline examples share one document. Use unique IDs and register page shortcuts only in the shell.
For an open dialog, a fixed page anchor or an example that moves focus on arrival, import `isolatedDocs` from `#.storybook/preview`.
Set `parameters: { docs: isolatedDocs }` on the story. Set it on the meta only when the whole group needs it.

The isolated preview loads in a frame as you scroll. Edit its args in Canvas.
Keep dialogs that open on a press inline so the reader can edit them on the docs page.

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
The Storybook guides scope their layout to the docs canvas. In the app, modules cover `HephaestusMark`, the frame of `HephaestusFlame`, the landing scene, the fade of a streaming answer and `ToastHost.module.css`.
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
On Workspace practices, it also marks the reader: the **You** bracket over a bar and the pin on a tile.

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

A detail surface goes in a `DetailDrawerStack` level (`src/components/patterns/details/drawer/`) when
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

### Drawer or sheet

Use a sheet for a single record, such as a settings change.
Put long content in a named `SheetBody`. Keep the title, close button and actions outside the scrolling region.
Use a drawer if a person can drag the panel or follow a path through several records.
Give a drawer with several snap points a handle so keyboard users can change its height.

Use `DetailDrawerStack` for the Practice profile and other linked levels.
On wide screens, leave 8 px around the drawer. Each covered level has a strip that takes the reader back to it.
Keep that target with reduced motion.

On a phone, use the full width and keep Back and the parent in view.
Put the rest of the path in the **Earlier levels** menu.
Use `levelPathAt` with the current drawer level so a breadcrumb respects the exit transition and unsaved changes.

A page does not load the stack, the header and the path row of a level. The first level that opens loads them (`drawer/level-parts.ts`).
If that load takes more than a second, `LevelPending` opens in the place of the level.
Do not import `drawer/level-frame.tsx` directly. Such an import puts the code back in each page that opens a level.

[UI SDK](https://ui-sdk.dev/docs/react/components/drawer) drives the strip position with `--drawer-stack` as the front level moves.
A press on the page closes the stack. A press on Back or Escape closes the front level.

### Panel regions

Use `DrawerHeader` and `DrawerBody` for a read-only panel. Keep a visible close button in the header.
Add `DrawerFooter` when the panel has actions that must stay in view. Each region reaches both edges of the panel.
Only `DrawerBody` scrolls.
A direct child of `DrawerBody` does not shrink, so a caller may make the body a flex column to space its blocks.

- **A form's actions are the level's `DrawerFooter`.** Thus, the `<form>` is the level.
  It uses `flex
  min-h-0 flex-1 flex-col` and wraps its own `DrawerBody` and `DrawerFooter`.
  A sticky bar inside the body inherits that body's padding.
  It stops short of both edges and leaves dead space below it at the end of the scroll.
  Negative margins to cancel that padding create the same defect later.
- **The panel is the measure.** A `max-w-*` on the controls is a page-era convention. Inside a panel sized
  for the form it only strands the footer's buttons to the right of the fields. Cap *prose* instead,
  which is what `WorkspacePracticeDefinitionPreview` does.
- **Give the path its own row.** Put the dismiss button beside the path in `DetailDrawerHeader`.
  Use `LevelHeader` for a record. Its mark sits beside the title, and badges and details go below the title.
  A summary moves below the title block when the two do not fit side by side.

  A picture summary, such as a ring and its counts, can sit beside the title.
  It wraps below the title below `sm`.

### Content under a fixed edge

Never cut a line of text with an edge that nobody can see.

- **A control that stays at the top of a page** is a `StickyBar`. The text fades out below it.
- **The body of a dialog, a drawer, a sheet or the sidebar** has `SCROLL_EDGES`. An edge fades only while more content is behind it.
- **A line or a ground of its own** makes the edge visible. A table header and a dialog footer have one, so they need no fade.

Do not blur text behind text.
The floating navigation button on a phone has a solid ground.

### The current entry of a list

Mark the current entry of an outline with color and a line or a ground, not with a heavier weight.
A heavier label is wider: it can wrap in another place, and the list moves while the reader scrolls.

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

Use `LoadingRegion` for a group of decorative placeholders. Give it a label that says what loads.
Keep headings, captions, and controls outside it. A busy ancestor can delay the announcement until the placeholders disappear.
The `hephaestus/no-busy-announcement` rule checks for a status or a hidden loading message directly inside a busy element.

| The thing that is loading | Show |
|---|---|
| A region whose shape you know at author time — list, table, card grid, form, page body, drawer body | A skeleton mirroring that shape, inside the region's real container |
| A control the reader just activated — button, switch, row action, select | `pending` on `Button`, `Switch` or `SelectTrigger`. The label changes at once ("Saving…"): it confirms the press. The control shows its spinner only after a second. A toggle in a `ToggleGroup` takes `pending` too but keeps its label: its pressed state confirms the press. `hephaestus/no-spinner-in-button` refuses a spinner placed by hand. |
| Anything else under ~1s | Nothing. Gate it with `usePendingSpinner` (`@/lib/use-pending-spinner`), which wraps the owned [spinner state machine](src/lib/use-spin-delay.ts). Do not hand-roll the timer. Its state machine must be discrete, or the effect re-arms. |
| A whole route transition | The router's `pendingComponent`. It already delays 1000ms with a 500ms floor |

`Button`, `Switch`, and `SelectTrigger` report the request with `aria-busy` while `pending` is true.
This state follows the request, including the time before the spinner appears.
The button ignores a second press. The switch stays read-only. The select still accepts another choice.

Below 1s a reader perceives the result as immediate and
[needs no feedback at all](https://www.nngroup.com/articles/response-times-3-important-limits/).
A state that appears and vanishes inside that window reads as a fault.
[Primer](https://primer.style/product/ui-patterns/loading/) shows nothing under one second.
[Carbon](https://carbondesignsystem.com/patterns/loading-pattern/#skeleton-states) puts a skeleton only on the first load of a container or data region.
It never puts one on a toast, a menu, a dialog or a loader.

### One failure, one alert

When a page cannot read its list, it shows one alert with one Retry, not one for each part that depends on the list.
`combineReadFailures` joins the failed reads, and its Retry reads each of them again.
A tool view of Work keeps the numbers that it did read.
The Yours and Workspace views of Work show no chart over a list that they could not read.

### Sections that read different parts

One failure gets one alert only where the parts depend on one read.
The Profile has three sections, and each reads another part of the product.
There, each section loads and fails alone, and a failed section leaves the other two in use.
After Retry loads a section, focus goes to the heading of that section.
Give each alert its `retrySubject`, so that two Retry buttons on one page have different names.

A number that two sections show comes from one read, and the page gives it to both.
The section that does not own the read shows no number while that read loads or after it failed. Its own content stays in use.

### Tabs inside a section

`Tabs` removes a panel that is not selected, with the state of each part in it.
Set `keepMounted` on a panel that holds a form or a list that the reader can unfold.
Thus, an answer in writing is still there after a look at the other tab.

### An answer in writing

A part that holds a form stays mounted while its data reads again. The text that the reader writes lives in that form.

- A list that folds hides only a card that the reader has not seen (`FeedbackCardList`).
  A newer card does not move a card with a form behind the fold.
- A refresh that fails keeps the cards of the read before, under a notice with Retry.
  Give the part `refreshFailure` beside its `ready` state. Do not put the error in the place of the cards.
  `lastReadState` keeps the last read only after a lost connection or a server failure.
- A refused read removes the cards, and a draft with them.

### A list that reads again

A list keeps its rows while it reads for new filters, and marks them stale.
Thus, the row that gave a command keeps the focus, and the page does not change height twice.
Set `aria-busy` and `data-stale` on an element with the class `contents` around the rows (`ReviewListRows`).
`styles.css` then shows the rows in grey. The text keeps its contrast.
Leave out the count while the rows are stale: it belongs to the earlier filters.

For a paged list, `useEarlierRows` supplies the earlier rows as `placeholderData`.
It shows the skeleton instead in three cases:

- The workspace or the order changed. The page arranges rows by the order in the address.
- The earlier list had no rows. Its empty text would make a claim about filters that nobody has read.
- A read of these filters failed. Rows must not come back after a refusal.

### An answer with quotes

A quote from a person's work shows only while the reader can open that work. The server checks this on each read.
Thus, read each answer that can hold a quote with `useEvidenceRead`, or `useEvidenceReads` for a list (`@/runtime/tanstack-query/use-evidence-read`).

- Each mount reads again, also when the cache holds an answer that looks fresh. Until that read succeeds, the part shows its loading state.
- The cache keeps nothing after the reader leaves the page.
- A failed read shows no earlier answer. A refusal also removes the answer from the cache.
- Nothing reads again in the background. Thus, a form in the part keeps its text.
  To read again, mount the part again with a `key`, such as the state of a Review that completes.
  After a write, invalidate the query.
- A refused write also reads again: the answer can have changed.
- Two parts that mount at different times make two requests for one answer.
  If a page and a part inside it show the same answer, the page reads it.
  The part takes the state as a prop.

Do not spread the options of this policy by hand.
`hephaestus/no-direct-quote-read` refuses each other read of such an answer.
If a new operation answers with text from the work and no `quote` field, add it to the list in that rule.

### A value that arrives later

A value that arrives after the page is on screen keeps its place.
Reserve the space of the value before it arrives, or hold back the region below it until the read ends.
`ShowTurnedOffSwitch` reserves the width of its count with digits of one width.
The first time, People holds its list until the strip above it is read, because an empty strip takes no space.
Do not put a placeholder of a fixed height where the usual result is nothing: the placeholder then moves the page each time.

### A page that writes when it loads

Some pages record something when they load, such as the first read of feedback.
Give such a page `loadWrites` in its navigation entry. The sentence says what the page records.
The sidebar entry, the tab and the result in Search take their `data-agent-confirm` mark from it.
Give each other link to the page the same mark, so that an assistant in the browser asks the person first (ADR 0170).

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
Keep repeated keyboard navigation immediate. Move a selection marker only when the movement helps the reader follow the change.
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
| Dropdown menu or popover | 150ms in, 100ms out |
| Dialog or accordion panel | 200ms in, 150ms out |
| Tab indicator | 150ms |
| Drawer or side panel | 280ms in, 200ms out |

A drawer enters in more time than it exits. Enter is the reader orienting. Exit is getting out of
the way ([Material](https://m2.material.io/design/motion/speed.html): 225/195 and "transitions that
exceed 400ms may feel too slow"). Split the curve by direction: decelerate in
(`cubic-bezier(0.05,0.7,0.1,1)`), standard out (`cubic-bezier(0.2,0,0.38,0.9)`). In Tailwind classes they are `ease-enter` and `ease-exit`. A dismissible side
panel takes standard out, not accelerate — it can come back.

**Never use `ease-in` for UI.** It starts slowly, so the response seems late.

**Match the motion to the origin and size of the change.**
A positioned popup starts at 95% of its size. A larger dialog starts at 98% so the edges travel less.
Let the accordion panel transition to the height that UI SDK measures. Reverse the transition from its current height if the reader changes direction.
See [Apple on motion](https://developer.apple.com/design/human-interface-guidelines/motion) and [Emil Kowalski on the origin of a transform](https://emilkowal.ski/ui/7-practical-animation-tips).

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

**Limit overlay transitions to transforms (including scale and translation), opacity and filters.**
Anything resolving to `width`/`height`/inset must be constant, or scoped to the axis where it is constant.
A survivor's geometry must never depend on the element that is leaving.

**The Storybook suite runs under `prefers-reduced-motion: reduce`** — the `storybook` project in `vite.config.ts`
sets it on the Playwright context so play functions are deterministic. Every `motion-reduce:` rule is therefore the branch under test.
No story can assert travel distance, an easing curve or a peek width.
Reduced motion zeroes those values.

Open the interactive story to check the timing with motion enabled.
The preview stops the animation clock during automated tests and restores it after an interactive play.
Check a quick reversal, dismissal with Escape and focus after dismissal.

Pin a motion regression on something reduced motion leaves alone.
Examples include the presence of `data-starting-style`, an attribute's sequence over frames, or the class list itself.

**A popup that mounts already open never animates in, and takes no focus.**
UI SDK shows it at rest, with no `data-starting-style` frame, and moves no focus into it.
A drawer level mounted by URL state hits this.
So does a popup that a press elsewhere mounts open.

Mount it closed and open it one layout effect later.
`useArrived` (`src/components/patterns/details/drawer/use-arrived.ts`) does this and explains why.

## Status vocabularies

Every enum a practice surface renders goes in `domain/`, or in the one part that uses it, next to its user.
It is a `StatusDefs` and renders through `StatusBadge`. The icon is required and unique within its enum because badge variants
collapse, and colour alone fails WCAG 2.2 SC 1.4.1. **Nothing else may hold words, a colour or an icon for an enum value**.
A bare `<Badge>` next to a registry badge reads as the same family.
Thus, a *setting* becomes indistinguishable from a *provenance state*.

A registry entry that would be identical for every value is not information. Say what to do about it
in a sentence instead.

A server value that this build does not recognize uses `definitionFor` and a neutral unknown state.
Keep its meaning unknown instead of choosing a known status as a fallback.

### The status of a question

Only a question has a status, because only answers to the same question compare.
A competency, a learning outcome, a practice and a page collect questions. They show how many of their questions have each status.
Use `QuestionStatusRing` and `QuestionStatusCountList` for that. Never add the statuses up to one status or one figure.

A screen that shows the work of everyone shows counts of Checks and never a status.
The data has two shapes for that: `OwnQuestion` with a status, and `CountedQuestion` with a count of Checks and no field for a status.
Make a `CountedQuestion` with `countedQuestion`, at the boundary where the data arrives. It copies the key, the question and the count, and nothing else.

`CompetencyEvidenceList`, `QuestionList` and `EntryEvidence` take `scope` with the shape that belongs to it.
The scope decides what a part shows. Do not decide from the presence of a field.
A part for everyone reads only the fields of its shape, because an object can carry a field that its type hides.
Do not add an optional personal field to the shape of everyone.

A part that takes `scope` also takes `reader`: the workspace and the account that reads.
It mounts again all that it holds when the scope, the workspace or the account changes. `readerKey` gives the key.
So an open question, a Check or a list of Findings of one reader never stays on the screen for another.
Do not reset one state for this. Give the key to the part.

Show the reader's counts only beside a read that succeeded. Do not show them above a failure, a refusal, or an address that names nothing.
The same rule holds for the name, the summary and the notices of an entry from an earlier read (`LearningEntryLevel`).
A status that this build does not name counts as Unknown in the ring and in the list, so the parts add up.

Draw a ring of shares with `ShareRing`. It is a picture only, so the same numbers stand beside it as text.

A question without a clear change shows no change. Do not write "no change" in its place.

### An outcome, an activity and a resource

One level shows each entry of Learning: `LearningEntryLevel`.
The level and `CompetencyList` know nothing of Reviews. `entryEvidenceParts` and `CompetencyEvidenceList` give them the counts, the questions and the Findings.
A screen names an entry by its type, such as "Competency" or "Practice". Take the name and the icon from `learning-entry.ts`. Do not write "learning entry".

A competency has its own icon and color. Take both from `getGroupVisual`.

- An outcome starts with its questions. Then "Try this" offers activities and resources, in the order of the workspace.
- An activity starts with what to do, and then says how a person notices that it worked.
- An activity or a resource without a question or a Finding says nothing about Reviews. Nothing is missing there.

The learning outcomes of a competency stand under it, in the list and in its level.
A learning outcome shows counts of questions. Do not mark it as reached, and do not show a share of outcomes that are done.
A person can mark their own goal as reached. That says nothing about the outcome.

## Icons of concepts

A concept of the product has one icon, and the icon has one meaning.
`src/components/icons/concept-icons.ts` holds them: AI, a review, a practice, a conversation with Hephaestus, a connection.
The sidebar, Search, empty states and settings import them from there.
Each navigation icon has its label beside it, or a tooltip while the sidebar is folded.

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

`DocLink` (`src/components/patterns/details/DocLink.tsx`) does all of this.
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

- A menu button that waits takes `disabled` and `focusableWhenDisabled` on its `DropdownMenuTrigger`, not only on the `Button` inside.
  The trigger opens on Arrow Down and Arrow Up by its own state.
- While the request runs, its control takes `pending`, not `disabled`. Chrome moves focus off a disabled button, to the page. `hephaestus/confirm-keeps-focus` refuses an `AlertDialogAction` that puts its request in `disabled`.
- When a dialog closes after its trigger left, UI SDK returns focus to the trigger's neighbour.
- A control can leave while it has focus, or its open dialog can unmount with it. Then `useFocusOnLeave` (`@/lib/hooks/use-focus-on-leave`) sends focus to a heading with `tabIndex={-1}`. Name the heading where the reader acts next. Clear in `FilterToolbar` sends focus to the toolbar.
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
