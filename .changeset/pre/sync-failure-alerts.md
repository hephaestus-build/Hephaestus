---
"hephaestus": minor
---

Two new alerts tell you when your stored work falls behind GitHub or GitLab.
`HephaestusSyncErrors` fires when sync calls return errors run after run. For GitLab, it counts only GraphQL answers that carry errors.
`HephaestusDeletionSweepsSkipped` fires when Hephaestus repeatedly cannot confirm which items were deleted, so it keeps them.
