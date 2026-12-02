# Traps — things that pass while being wrong

Everything here fails **silently**. A green run is not evidence against any of them.

## 1. A just-opened overlay reads as invisible for one frame

UI SDK mounts the panel with `data-starting-style`.
It clears the attribute one frame later.
During that frame, the panel can compute to `opacity: 0`.
A bare `toBeVisible()` then fails on a perfectly mounted element.
It is **not** a duration problem: the attribute is a lifecycle marker.

The story canvas makes that frame opaque (`webapp/.storybook/vitest.setup.ts`).
A story that opts back into real time with `withAnimationTime` does not get that.
Neither does a browser test.
There, use `expectSettledVisible` / `settledPopup()` from `webapp/src/stories/overlay.ts`.

## 2. `animation.finished` **rejects** when the animation is cancelled

`AbortError`, not a resolution — and a popup that re-positions while opening replaces its own enter
animation routinely. Any settle helper must `.catch()` the rejection and treat it as an outcome
(`webapp/src/stories/overlay.ts`). Without the catch the helper throws on the ordinary path.

## 3. A hook suppression aimed at the `useEffect` line suppresses nothing

`docs/contributor/local-verification.mdx` § oxlint traps owns this.
The two effect rules report on the `setState` line inside the effect.
One `setState` usually triggers both.
A directive naming `react-hooks/rules-of-hooks` silences every hook diagnostic in the component.
The build fails about the directive instead.

## 4. One story's MSW handlers answer for the whole Docs page

`webapp/AGENTS.md` § Container/presentation split owns this: a story file installs no handlers at
all, and `scripts/check-presentational-components.ts` enforces it. The symptom is a Docs page that
renders every sibling as the error state while every isolated story stays green.

## 5. `test:storybook` does not run the brand-asset check — CI does, right after

The `Quality / Webapp stories` job runs the webapp package's `export:assets` immediately after `test:storybook`.
It fails if any exported asset is dirty afterwards.
Thus, the job can fail after printing a clean pass line. If a change moves or renames a story that exports an asset, run
`vp run --filter webapp export:assets`.
For that change, commit the result.
`/fix-ci` lists the paths.

## 6. A hand-rolled stateful wrapper swallows the spy in `meta.args`

If the wrapper passes its own `onChange` instead of `{...args}`, the `fn()` declared in `meta.args` is unreachable.
It can never be called or asserted, and it never appears in the Actions panel.
The file still looks fully instrumented. Use `Stateful` / `StatefulPatch` from `webapp/src/stories/stateful.tsx`.
