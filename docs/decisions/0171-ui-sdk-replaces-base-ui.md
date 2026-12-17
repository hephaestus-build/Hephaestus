# ADR 0171: UI SDK replaces Base UI

**Status:** Accepted
**Date:** 2026-11-30, amended the same day
**Authors:** Felix T.J. Dietrich

## Context

The webapp's primitives in `webapp/src/components/ui/` get their behavior (keyboard, focus, ARIA and open state) from Base UI.
On 2026-11-29 we started to adopt UI SDK one primitive at a time, behind wrappers in a separate `components/ui-sdk/` folder, with Base UI for everything else ([#5619](https://github.com/hephaestus-build/Hephaestus/pull/5619)).
`webapp/DESIGN.md` § Behavior layer recorded that rule.
Two behavior layers for one set of primitives cost more than they give: each primitive has two possible sources, the wrappers duplicate the exports of `ui/`, and an overlay of one layer can stack on an overlay of the other.
UI SDK also has primitives that we build by hand today, such as date input, number input, field and toast.

## Decision drivers

- One behavior layer for every primitive, so a reader of `ui/` finds one source.
- One shape for every primitive, the same one UI SDK documents, so the docs that ship with the package describe our components too.
- Two focus managers never stack in one overlay stack.
- Our tokens stay. No second palette.

## Considered options

1. **Keep Base UI.** No migration cost. We keep building date, number and toast behavior by hand.
2. **Adopt UI SDK one primitive at a time behind wrappers (the 2026-11-29 rule).** Each step is small and reversible. Two layers stay in the app for an unknown time, each wrapper duplicates the exports of `ui/`, and overlays must still move as one unit.
3. **Replace Base UI in `ui/` itself, one family per pull request (chosen).** Each `ui/*.tsx` file imports UI SDK parts directly. Each pull request is large, and the app carries both libraries until the last family moves.

## Decision

1. **UI SDK supplies the behavior of every primitive in `webapp/src/components/ui/`.** Each file there imports `@ui-sdk/react/<part>` directly. There is no wrapper folder. A primitive takes UI SDK's shape: a root and its parts, `render` to change an element, and state as data attributes and CSS variables. When that shape changes a prop or an export, the same pull request changes every caller.
2. **The move goes by family, in this order:** controls and disclosure; then overlays (dialog, alert dialog, sheet, drawer, popover, hover card, tooltip, menu, select, combobox) as one unit; then every other Base UI import. The last pull request removes `@base-ui/react` from the webapp and the lockfile.
3. **New UI uses a UI SDK primitive where it replaces hand-rolled code,** for example date input, date picker, number input, field and toast. A primitive with no UI SDK part (table, card, badge, chart) stays owned markup.
4. **`@ui-sdk/core/web.css`, themed with our tokens, gives every part its base look.** `src/styles.css` imports `@ui-sdk/core/layer.css` first, which declares the `ui-sdk` layer, then imports Tailwind, then `web.css` in `layer(components)`. A theme stylesheet sets each `--ui-*` token from our tokens, so a component that UI SDK ships looks like ours from its first use. A primitive in `ui/` keeps only the classes that make our look differ from that base. The import lands after the overlays move, in one pull request with a screenshot diff of every story: the Base UI overlays carry UI SDK's `data-slot` names, so `web.css` would restyle them too. The webapp imports no `@ui-sdk/web`: its web components have no JSX types.
5. **A part keeps its own `role`, `data-slot` and state attributes.** A caller that needs another role or slot passes it on the element in `render`. A selector never depends on a slot name that a part overwrites.
6. **Pin both packages together.** `@ui-sdk/react` and `@ui-sdk/core` have one exact version: the newest that the release age in `pnpm-workspace.yaml` accepts. Take the version from the npm registry, and read the docs in `node_modules/@ui-sdk/react/docs/`, not the website. Before a primitive moves or the pin changes, search the [UI SDK issues](https://github.com/vercel-labs/ui/issues) for that component.
7. **This ADR decides the component layer only.** The agent bridge (`@ui-sdk/*/agent`, `createAgent`, `registerTools`) and the `data-agent-*` marks are decided by ADR 0170.

## Consequences

- Good: one behavior layer. A reader of `ui/` finds the source of a behavior in one place.
- Good: a button that renders a link stays a link in the accessibility tree.
- Good: date, number, field and toast behavior can come from the same layer instead of owned code.
- Bad: UI SDK is in beta. An API can change between betas, and each bump needs the story suites.
- Bad: bus factor. One npm account publishes UI SDK, and one person wrote most of its code.
- Bad: until the last family moves, the app loads both libraries. Each pull request records its bundle growth.
- Bad: `ui/` is no longer a shadcn registry install. A `shadcn add` writes Base UI code and must not run over these files.
- Bad: `web.css` also styles `a`, `hr`, `code` and `kbd`. The theme stylesheet must give them back the look that Tailwind's base gives them.

## Confirmation

- `no-restricted-imports` in `webapp/.oxlintrc.json` refuses `@ui-sdk/web`, and `@ui-sdk/core/web.css` from a script, where Tailwind's base would reset it. It also refuses `@ui-sdk/*/agent` outside `src/lib/page-tools/`, the one bridge of ADR 0170 decision 1.
- The stories of each primitive assert its keyboard and ARIA behavior. `vp run test:webapp:stories` runs them in CI.
- After the last family moves, the webapp does not depend on `@base-ui/react`, so an import of it does not resolve. The lockfile still lists it for the docs site's Fumadocs theme.

## Revisit trigger

- UI SDK publishes no release for 60 days, or its npm owner changes.
- A release has no npm provenance.
- A bump needs a caller to change, or breaks a story that this decision depends on and that no pin can avoid.

## Sources

- [UI SDK, Parts and Composition](https://github.com/vercel-labs/ui): a part keeps its roles, `data-slot` and state attributes over props, and `render` can replace the element. This gives decision 5.
- [UI SDK, Styling and Animation](https://github.com/vercel-labs/ui): UI SDK adds its CSS in the `ui-sdk` cascade layer, which the app declares first. This gives decision 4.
- The `ui-sdk` skill, `references/styles.md`: `web.css` goes in the global stylesheet after Tailwind, in `layer(components)`, and an app themes it through its `--ui-*` tokens. This gives decision 4 as amended. The earlier text refused `web.css` because its default focus ring has about 1.3:1 contrast. Our `--ring` replaces that token.

## Update — 2026-12-15: Hephaestus owns the primitives and their base look

**Why.**
On 2026-12-03, [shadcn 4.24.0](https://github.com/shadcn-ui/ui/releases/tag/shadcn%404.24.0) added UI SDK as a component base.
Its [registry](https://github.com/shadcn-ui/ui/tree/e6e247e855b0a72d056db5645541a39399ddf6da/apps/v4/registry/bases/ui-sdk/ui) distributes styled React source.
The project that installs a component owns the copy. A later registry change does not update that copy.
Our primitives use the same SDK behavior.
They also carry product requirements for keyboard focus, motion, pending feedback and layout.
The CLI [skips a changed local file](https://github.com/shadcn-ui/ui/blob/shadcn%404.24.1/packages/registry/src/updaters/update-files.ts#L201-L301) unless it runs with `--overwrite` or a person confirms its prompt.
An overwrite replaces the local file, and these requirements go with it.
Decision 4 also did not happen: our classes style every part, and the SDK default theme would add a second source for the look.

**Decision 1, added.**
Hephaestus owns the source, public interface, tokens and stories of each primitive.
The docs of the installed SDK are the behavior reference.
For a new primitive, a rewrite or a defect, a maintainer can compare the shadcn UI SDK source of the same component.
Take a change from that source only when it fixes a named defect or meets a named product requirement.
The pull request records the upstream revision and the reason, and the primitive's story shows the case.
Review each new dependency separately.
Never run a registry install, overwrite, reinstall or preset over `ui/`.

**Decision 4, replaced.**
Hephaestus owns the base look.
`src/styles.css` imports `@ui-sdk/core/layer.css` first.
Our tokens and state selectors style each part.
The webapp imports no `@ui-sdk/web`.

The SDK default theme, `@ui-sdk/core/web.css`, is optional.
Before a trial, name the local styles that it can replace.
A trial maps the `--ui-*` tokens to our roles, and imports `web.css` after Tailwind in `layer(components)`.
Compare every story before and after the change: both themes, narrow layouts, focus and reduced motion.
Also compare links, rules, code and keyboard labels outside the primitives.
Adopt the sheet only if every story looks the same as before and the trial deletes styles that we maintain.

**Consequences, replaced.**
These two replace the consequences about `shadcn add` and `web.css`:

- Bad: we read registry changes to the components that we have by hand.
  The configured base selects the implementation that the CLI writes. Even a UI SDK base can replace local behavior.
- Bad: our styles must cover each new SDK part. A global SDK theme can also change ordinary HTML and every matching slot, so its adoption needs its own review.

**Confirmation, added.**
When a change copies source from the shadcn registry or another project, the pull request names the revision, the local requirement and the story that verifies it.

**Scope.**
The webapp has no `components.json` and no `shadcn` package ([#6576](https://github.com/hephaestus-build/Hephaestus/pull/6576)).
`@shadcn/lint` stays. `webapp/.oxlintrc.json` says how it finds the theme and the primitives.
This update decides nothing about client packages or registry publication.
