---
"hephaestus": minor
---

The API can read the workflow of a practice, save a change as a draft, publish the draft and use it. The database records who published a version, if it was tested, and if the changed check still expects the same. A person's data export includes the publications of that person, and an erasure removes the person from them.

If you call the API or the MCP tools with your own client, change two things:

- **Name the version.** To save a draft of a practice that exists, send `expectedVersionId`. The HTTP route `PUT /practice-drafts/{practiceSlug}` and the MCP tool `save_practice_draft` refuse a save without it. If somebody changed the practice after you read it, they refuse the save too.
- **Read a list.** `PUT /practice-drafts/{practiceSlug}` answers with a list of drafts. The first one is the practice in the address.

A practice folder can now contain a workflow package. Before, the save refused such a folder.
