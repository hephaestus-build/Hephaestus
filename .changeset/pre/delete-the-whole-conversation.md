---
"hephaestus": minor
---

You can delete your whole conversation with Hephaestus in a workspace. On the conversation page, open **Conversation options** and select **Delete this conversation**. Hephaestus erases every message, the answers that used them, and any answer that it has not finished. Messages in Slack stay in Slack. A discussion with your team stays. After a database restore, erasure recovery deletes the conversation again: a recovery manifest lists the fact as `CONVERSATION_DELETED` (see the erasure recovery guide).
