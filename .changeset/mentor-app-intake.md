---
"hephaestus": minor
---

`hephaestus.mentor.runtime.app-questions-enabled` defaults to `false`. Turn it on to let people ask Hephaestus in their own conversation and delete their whole conversation in a workspace. In Helm, set `config.appQuestionsEnabled` to `true`.

People can delete their own questions or clear their personal conversation at any time. What they delete stays deleted when Hephaestus restores their data from backup during erasure recovery.

Questions from a deleted workspace stay in the person's account. If Hephaestus did not finish answering a question, the person can ask it again there.

**Operators:** Use a stopped upgrade. Stop every role before you start the new release. After a rollback to an earlier release, a workspace purge deletes the app questions written there since this release, along with their answers.
