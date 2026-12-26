---
"hephaestus": patch
---

Model calls that start at the same moment no longer pass a workspace's AI budget together: each call starts only when its upper bound fits under what the budget has left. A capped budget now also refuses a call at once when a call of the month has an unknown cost, or when the call has no upper bound, such as a call of a model without a price.
