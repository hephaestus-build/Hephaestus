#### 🔴 Update scripts that read review traces

- **When:** before the window
- **Action:** Prepare clients that use the new Evaluation paths. Switch to these clients when you upgrade the server.

All these requests use `GET`. Keep the prefix `/workspaces/{workspaceSlug}` and the query parameters.

| Previous path | New path | New operation |
| --- | --- | --- |
| `/practices/items/{itemId}/trace` | `/evaluation/traces/items/{itemId}` | `getItemEvaluationTrace` |
| `/practices/items/{itemId}/own-trace` | `/evaluation/traces/items/{itemId}/mine` | `getOwnItemEvaluationTrace` |
| `/my-reviews/{reviewId}` | `/evaluation/traces/mine/{reviewId}` | `getMyEvaluationTrace` |
| `/practices/reviews/{reviewId}/trace` | `/evaluation/traces/reviews/{reviewId}` | `getReviewEvaluationTrace` |
| `/practices/reviews/{reviewId}/calls` | `/evaluation/traces/reviews/{reviewId}/calls` | `listEvaluationTraceCalls` |
| `/practices/reviews/{reviewId}/calls/{callId}` | `/evaluation/traces/reviews/{reviewId}/calls/{callId}` | `getEvaluationTraceCall` |

The server no longer has `/practices/reviews/lineage`.
Read the trace of the item or of the review instead.
