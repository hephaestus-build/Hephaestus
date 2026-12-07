---
"hephaestus": minor
---

`hephaestus.mentor.runtime.app-questions-enabled` (Helm `config.appQuestionsEnabled`) defaults to `false`. It lets people ask Hephaestus in their own conversation and delete their whole conversation in a workspace. Keep it off until a release that answers app questions: while it is on, questions are stored but not answered. If you turn it on and then off again, the questions already stored stay. The people who asked them can delete them, and a person-data erasure deletes them too.

People can delete their own questions or clear their personal conversation at any time, also while the setting is off. What they delete stays deleted when Hephaestus restores their data from backup during erasure recovery.

After a rollback to an earlier release, a workspace purge deletes only the app questions stored in that workspace, with their answers. This release stores app questions only in each person's own conversation, which belongs to no workspace, so a purge keeps them.
