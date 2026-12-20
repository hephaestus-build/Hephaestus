---
"hephaestus": patch
---

Feedback no longer names a part of your work that the review did not check as a problem.
Before, a review that ran out of calls could report "the time limit is unverified for 38 of 40 connectors" as something to fix, although it never read those files.
A problem is now always a defect that the review read and confirmed.
When a review cannot confirm a problem before its limit, it ends without a result for that practice and says that its budget was the reason.
