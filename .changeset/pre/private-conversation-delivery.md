---
"hephaestus": minor
---

As a workspace admin or owner, you can still review feedback on the work and check delivery to practice pages. Practice reviews omit feedback for private conversations from lists, counts and history.

If you use the API, stop reading `conversationEntryId` on copies in feedback reviews. A review request for a conversation feedback ID now returns 404.

**Operators:** Before the upgrade, update scripts that read copies or count feedback in Practice reviews.
