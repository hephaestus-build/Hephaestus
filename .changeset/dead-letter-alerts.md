---
"hephaestus": patch
---

The `HephaestusInboxDeadLetter` alert now reads the time of the newest dead letter from the database, through the new gauge `integration_inbox_newest_dead_timestamp_seconds`. Thus, a server restart does not hide a dead letter. The alert fires until 6 hours after the newest dead letter and ends a few minutes after you replay the recent ones. Its label is `provider` instead of `kind`.

The alert also fires for an event that ends because its lease expired, for example when the servers that handle it stop. The log record `integration.event.captured` reports that event with the reason `lease-expired`. Before, that dead letter raised no alert and had no log record.
