---
"hephaestus": patch
---

Operators can now see why reviews wait for their model pool. The pool's held count names the reason, such as a starting sandbox or a full pool. A new gauge shows how long a starting sandbox has kept the pool's place, and another counts sandboxes by state and claim. The new alert `HephaestusReviewPoolHeldWithoutSandbox` fires when a pool waits for a starting sandbox while no review sandbox runs.
