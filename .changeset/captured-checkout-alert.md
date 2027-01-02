---
"hephaestus": patch
---

Remove the alert for captured checkouts that a server cannot build again.
For operators, the server no longer makes these copies, so `HephaestusCheckoutUnverified` and its metric `evidence_checkout_copies_total` are gone.
Remove both names from your own dashboards and alert routes.
