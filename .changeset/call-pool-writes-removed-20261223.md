---
"hephaestus": minor
---

The API no longer creates, changes or deletes model call pools, and no longer moves models into one. Each model still has its own pool that learns the provider's limit, and you can still list pools and models. **Operators:** a shared pool or a limit that you set through these calls stays in effect and you cannot change it after the upgrade. Set it as you want it before you upgrade.
