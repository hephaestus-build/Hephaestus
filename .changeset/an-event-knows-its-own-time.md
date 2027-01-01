---
"hephaestus": patch
---

An event that a sync finds now shows the time of the act and not the time of the sync. `item_event.occurred_at` holds the time that the provider gives for exactly this act, such as the opening, the close or the merge. It is empty if the provider gives no such time, for example for a push. Pages then show the time when Hephaestus stored the event, `item_event.recorded_at`. Exports hold both times.

The period that Hephaestus keeps an event and the seven days that a review can wait count from `recorded_at`. `item_connection.followed_since` says since when a connection supplies an item.

In `review_occasion`, the column `occurred_at` is now `recorded_at`. Change your own queries of this column.
