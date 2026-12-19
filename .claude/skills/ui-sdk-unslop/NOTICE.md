# ui-sdk-unslop attribution

This skill is adapted from `.agents/skills/ui-sdk-unslop/SKILL.md` in [UI SDK](https://github.com/vercel-labs/ui), at commit `7213cd402c7b42982bacd6d87ee654f97788a92f` (tag `@ui-sdk/core@0.1.0-beta.25`).
The `metadata` block in `SKILL.md` records the source path, tag and commit.

Copyright 2026 Vercel, Inc.
UI SDK is licensed under the Apache License, Version 2.0. `LICENSE` beside this file is a copy of it.
The source repository has no `NOTICE` file at that commit.

## Changes

Each changed part has a **(Hephaestus)** mark in `SKILL.md`. All other text is the upstream text, word for word.

- The frontmatter `description` names a webapp diff instead of a UI SDK diff, and the upstream `metadata.internal` flag is replaced by the source record.
- "A comment longer than three lines": `docs/contributor/` replaces `contributing/`. The sentence about the `comment-length` lint rule is removed, because this repository has no such rule.
- "JSDoc that repeats the name": the sentence about `pnpm lint` is replaced by "Write every JSDoc that way."
- "In examples, any comment at all": a note says that a story is not an example.
- Steps 3 and 6: the webapp commands and `webapp/tools/oxlint/rules/` replace the `pnpm` commands and the UI SDK lint scripts.
