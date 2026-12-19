---
"hephaestus": minor
---

Team workspace reviews run on the workspace's review model for every member. Members no longer have to choose their AI before their work is reviewed. The **AI choice** now covers your own questions to Hephaestus, and **No AI** still stops reviews and feedback about you. Until you choose, Hephaestus answers none of your questions.

Workspaces no longer require an AI choice, and the setup page asks for it without holding anyone back.

If you maintain an API client, stop reading `aiChoiceRequired` from onboarding responses.

If **Ask Hephaestus** has only a **Not declared** assignment, nobody can get an answer. A workspace admin must set up an **In-house** or **Cloud** assignment for conversations.

**Operators:** this release needs a [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Before it, give the members of each team workspace the notice for its reviews. A member whose choice was **In-house** can now be reviewed on a cloud model. See *Stop every role: no workspace requires an AI choice any more* in the migration guide.
