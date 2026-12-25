---
---

An action of the outbox can be withdrawn also while its attempt prepares the write. Each effect that can be withdrawn today already checks this before its write. Nothing that an operator or a user sees changes. The migration adds one allowed value and changes no row.
