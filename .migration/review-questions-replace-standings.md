#### 🔴 Update clients that read practice profiles

- **When:** before the window
- **Action:** Prepare clients that read review questions and the signed-in member's reviews. Remove the practice trend settings.

All paths in the table use `GET` and start with `/workspaces/{workspaceSlug}`.
The new lists use a cursor. Discard page numbers and request the first page without a cursor.

| Previous path | What to use |
| --- | --- |
| `/practice-profile/reviews` | `/my-reviews` |
| `/practice-profile/reviews/{reviewId}` | `/evaluation/traces/mine/{reviewId}` |
| `/practices/items/{itemId}/reviews` | Read your answers on the item at `/reviews/items/{itemId}/checks`. Each answer names the review. |
| `/practice-profile/overview`, `/practices/standings` | Use `/reviews/questions?work=MINE`. Each question has a `status` for your work. When the answers show a clear change, `change` tells you whether your work is improving or needs more attention. |
| `/practices/tiles`, `/practices/workspace-overview` | Read question counts for work you can open at `/reviews/questions?work=EVERYONE`. Shared counts omit personal status and change. |
| `/practice-groups/standings`, `/practice-groups/{groupSlug}/reviews` | Remove the group views. There is no group filter. |

Remove `hephaestus.practices.trend` and its values from your server configuration.
If you route alerts by name, replace `HephaestusPracticeProfileRouteSlow` with `HephaestusReviewRouteSlow`.
