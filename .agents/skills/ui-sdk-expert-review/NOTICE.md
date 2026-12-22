# ui-sdk-expert-review attribution

These files are adapted from [UI SDK](https://github.com/vercel-labs/ui), at commit `7213cd402c7b42982bacd6d87ee654f97788a92f` (tag `@ui-sdk/core@0.1.0-beta.25`):

| File | Source |
| --- | --- |
| `SKILL.md` beside this file | `.agents/skills/ui-sdk-expert-review/SKILL.md` |
| `.claude/skills/ui-sdk-expert-review/references/react-knowledge.md` | `.agents/experts/react/knowledge.md` |
| `.claude/agents/ui-sdk-react-expert.md` | `.claude/agents/react-expert.md` and `.agents/experts/react/expert.md` |

The `metadata` block in `SKILL.md` records the source path, tag and commit.
`.claude/skills/ui-sdk-expert-review/references/hephaestus-decisions.md` is ours. It replaces the upstream `.agents/experts/react/decisions.md`, which records decisions about UI SDK itself.

Copyright 2026 Vercel, Inc.
UI SDK is licensed under the Apache License, Version 2.0. `LICENSE` beside this file is a copy of it.
The source repository has no `NOTICE` file at that commit.

## Changes

Each changed part has a **(Hephaestus)** mark. All other text is the upstream text, word for word.

- `react-knowledge.md`: unchanged, except for one source comment on the first line.
- `SKILL.md`: the frontmatter `description` and the source record. The intro, § 1 and § 2 run one React expert on the files in `webapp/src/` that import `@ui-sdk`, instead of the six framework experts on the scope from `scripts/expert-scope.mjs`. § 3 lets the owner of the change decide the findings. § 4 uses `hephaestus-decisions.md`, has no "Last reviewed" step, and keeps `react-knowledge.md` unchanged.
- `.claude/agents/ui-sdk-react-expert.md`: one file holds the agent definition and the expert. The role, the read list, the review proofs, the triage and the test commands point to this repository.
