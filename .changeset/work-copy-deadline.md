---
"hephaestus": minor
---

A copy on the work that a review sends on its own now posts within two hours of the review, or not at all. A copy that could not start posting in that time, for example during a provider outage, is withheld with the reason "Deadline passed", and Hephaestus never posts it late. A copy that an admin approves, repairs or retries has no deadline. A copy that started posting before the deadline still settles as before, however long that takes. The alert `HephaestusFeedbackDeliveryStalled` now fires after one hour, and the new alert `HephaestusFeedbackCopyDeadlinePassed` fires for each withheld copy.

**Operators:** This release is a short stopped upgrade: stop every role before the migration, and start only servers of the new release. See the upgrade note "Stop every role before the copy deadline".
