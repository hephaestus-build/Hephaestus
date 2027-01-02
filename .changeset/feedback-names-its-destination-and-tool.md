---
"hephaestus": minor
---

The **Feedback** list of practice reviews shows only feedback that reached the work.
Each entry is **Delivered**, or **Withdrawn** after Hephaestus took the comment back.
**Overview** shows **Delivered by tool** in place of **Delivered and withheld**.

Before, the list and the overview had counts for withheld, failed and partly delivered feedback that Hephaestus no longer recorded.
These counts always said 0.

**API clients:** `GET /workspaces/{workspaceSlug}/practices/reviews/feedback/reasons` is gone.
`GET …/practices/reviews/feedback/locations` is now `GET …/practices/reviews/feedback/destinations` and returns `tool` and `count`.
The feedback list and its counts accept no `location`, `state`, `stopReason` or `partlyDelivered` filter.
Use `tool`, for example `GITHUB`, and `withdrawn`.
A review feedback response has no `location`, state, reason, copies, sends or decisions.
Read `deliveredAt` and `withdrawn`, and the tool from `item.kind`.
The feedback counts of a review and of the overview hold only `delivered`.
