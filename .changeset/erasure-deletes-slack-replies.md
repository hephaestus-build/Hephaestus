---
"hephaestus": minor
---

A person's erasure now deletes Hephaestus's own Slack replies that showed feedback about the person, also in other people's direct messages, so administrators no longer remove them by hand. The person-data page lists them under **Slack replies that Hephaestus deletes** and shows **Waiting for Slack to confirm deletion** while Slack answers. A delete that Slack answers with "not now", for example during Silent Mode, tries again for up to 24 hours. A reply that Hephaestus cannot delete stops the erasure and is listed for an administrator, who resolves it as before. A self-service account deletion no longer waits for an administrator because of such a reply. Hephaestus's other answers in a person's own Slack direct messages stay in Slack. Two new alerts, `HephaestusPersonErasureStuck` and `HephaestusSlackCredentialKeyMissing`, have rows in the operations runbook. The database upgrade applies by itself.
