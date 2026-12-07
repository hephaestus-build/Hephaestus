---
"hephaestus": minor
---

`hephaestus.mentor.runtime.app-questions-enabled` defaults to `false`. Turn it on to let people ask Hephaestus in their own conversation and delete their whole conversation in a workspace. In Helm, set `config.appQuestionsEnabled` to `true`. Turn it on only after every replica runs this release.

People can delete their own questions or clear their personal conversation at any time, also while the setting is off. What they delete stays deleted when Hephaestus restores their data from backup during erasure recovery.

Questions from a deleted workspace stay in the person's account. If Hephaestus did not finish answering such a question, it shows as ended, and the person can ask it again.

After a rollback to an earlier release, a workspace purge deletes the app questions written since this release, along with their answers.
