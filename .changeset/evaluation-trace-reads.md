---
"hephaestus": minor
---

In **Reviews**, open a review to see the questions it answered and the model calls it made. The separate trace panel and its saved links are gone.

**Operators:** Update clients that read review traces. Read a review at `GET /workspaces/{workspaceSlug}/evaluation/traces/reviews/{reviewId}`. When `contentState` is `SHOWN`, read `content.questions` for answer counts and omissions. Read `content.workflows` for the reasons a Workflow withheld an answer. Append `/calls` to list the model calls.

To list the answers about your work on one item, use `GET /workspaces/{workspaceSlug}/reviews/items/{itemId}/checks`. The old `/practices/checks` endpoints are gone.
