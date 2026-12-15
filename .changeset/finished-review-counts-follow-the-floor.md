---
"hephaestus": minor
---

The review queue shows how many reviews finished in the last hour and the last day only when the count is 0 or at least 5, in the console and in the `get_review_queue` MCP tool. A count of 1 to 4 shows as no count. For API clients: `finishedLastHour`, `finishedLastDay` and `finishedPerHourLastDay` of `GET /workspaces/{workspaceSlug}/practices/reviews/queue` can be null, and the two counts are 32-bit integers.
