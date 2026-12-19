---
"hephaestus": minor
---

Connections to the bundled PostgreSQL use a hybrid post-quantum key exchange (`X25519MLKEM768`) when the client offers it. The bundled PostgreSQL image moves to Debian 13, and it rebuilds the database indexes once when it first starts.

**Operators:** This upgrade is a stopped upgrade. Run it outside the busy hours. PostgreSQL rebuilds its indexes before it accepts connections. See *Stop every role while the bundled PostgreSQL rebuilds its indexes* in the migration guide.
