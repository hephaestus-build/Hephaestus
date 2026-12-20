---
"hephaestus": patch
---

A practice review close to its limit now records the problems that it confirmed.
Before, a review of a large change could spend its last model calls on reading and end with no result.
Once Hephaestus asks for the result, the review can read again only to correct a result that was refused.
When a result is refused because a search or an unread file is missing, the review can now search or read and send the result again.
Before, the third identical result ended the review, also when the review had read more in between.
If the review confirmed no problem and what it did not read could change the outcome, it ends without a result and says that its budget was the reason.
