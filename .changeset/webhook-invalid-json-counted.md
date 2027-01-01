---
"hephaestus": patch
---

Operators can now see verified provider deliveries whose body is not valid JSON. The receiver still answers them with `400`, and now logs `Refused webhook body` and counts them in `webhook_rejected_total` with `reason="invalid-json"`.
