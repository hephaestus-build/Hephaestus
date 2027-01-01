# Story titles and the sidebar

Omit the meta `title`. The `hephaestus/prefer-auto-story-title` rule checks this.
Storybook gets the title from the story file and the title prefix in `webapp/.storybook/main.ts`.
See [Find a story](../../../../webapp/DESIGN.md#find-a-story) for the four sections and the review questions.

- Put the story beside its component. For a primitive, register the live example in `src/stories/primitive-groups.ts`.
  For a shared pattern, register the file stem under one task in `src/stories/story-groups.ts`.
  Storybook checks the shared names at startup.
- Product titles follow the path below `src/areas/`.
  For example, `src/areas/accounts/account/settings/SettingsDialog.stories.tsx` gets `product/accounts/settings/SettingsDialog`.
  Tag the main view of a route with `page` and each detail level with `drawer-level`.
- Check links when a title changes. Storybook uses the title and the named export to make the ID.
  For example, `SettingsDialog` has the ID `product-accounts-settings-settingsdialog--account` for its Account story.
  Check `src/stories/recipes.ts` and the README capture in `webapp/scripts/export-assets.ts`.
- Put acronym and brand spellings in `webapp/.storybook/component-name.ts`.
- Keep a test across several primitives beside the primitives. Add its file stem to the checks in
  `webapp/.storybook/shared-stories.ts` so readers can find it under Design system → Checks.

- **Two story files never share a directory and a stem**.
  A story file never shares its stem with a sibling directory.
  Otherwise, Storybook files a leaf and a folder under one name. `gate:stories` fails on
  either.
- **A story never repeats its directory's name** — `detail-drawer/DetailDrawer.stories.tsx`,
  `index.stories.tsx` — while the directory holds any other story. Storybook folds that file into the
  parent node (`…/detail-drawer`, case-insensitively), where it shadows every sibling. `gate:stories`
  fails on it too.
