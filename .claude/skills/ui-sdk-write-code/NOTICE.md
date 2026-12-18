# ui-sdk-write-code attribution

This skill is adapted from `.agents/skills/ui-sdk-write-code/SKILL.md` in [UI SDK](https://github.com/vercel-labs/ui), at commit `7213cd402c7b42982bacd6d87ee654f97788a92f` (tag `@ui-sdk/core@0.1.0-beta.25`).
The `metadata` block in `SKILL.md` records the source path, tag and commit.

Copyright 2026 Vercel, Inc.
UI SDK is licensed under the Apache License, Version 2.0. `LICENSE` beside this file is a copy of it.
The source repository has no `NOTICE` file at that commit.

## Changes

Each changed part has a **(Hephaestus)** mark in `SKILL.md`. All other text is the upstream text, word for word.

- The frontmatter `description` names the webapp instead of the UI SDK repository, and the upstream `metadata.internal` flag is replaced by the source record.
- § 1: the twin table points to the installed UI SDK docs and to `webapp/src/components/ui/`.
- § 2: the knowledge and decisions files are the ones that `/ui-sdk-expert-review` keeps. Only the React bullet stays. The Vue, Svelte, Solid, web component and Angular bullets are removed.
- § 3: the rules of `webapp/AGENTS.md` and `webapp/DESIGN.md` replace `contributing/code.md`, and a line maps "core" and "adapter" to this repository.
- § 4: the webapp commands replace the `pnpm` commands and the ESLint idiom rules.
- § 5: the review checklist is the one in `react-knowledge.md`.
- § 6: the expert review applies to files in `webapp/src/` that import `@ui-sdk`.
- "Rulings for this repository" is new.
