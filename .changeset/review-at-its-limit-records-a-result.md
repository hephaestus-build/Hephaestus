---
"hephaestus": patch
---

A practice review now records what it found more often.
When a review is close to its limit, its last model calls can only write the result, and the result names what the review did not read.
Before, a review of a large change could spend these calls on reading and end with no result.
When a result is refused because a search is missing, the review can now run that search and then send the result again.
Before, this failed with every model that the review can require to submit.
