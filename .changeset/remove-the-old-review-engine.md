---
"hephaestus": minor
---

Practice reviews, conversations and report drafts now run on one private workflow runtime. The earlier engine, its sandboxes and the agent image are gone. A review no longer waits for a new budget, so the review queue has no reviews on hold for budget.

For operators, the chart uses the signed image in `images.runtime` and no longer accepts `images.agent` or `sandbox` settings. The runtime deletes its state of a review 30 days after the capture of the work.
