---
"hephaestus": patch
---

The `HephaestusConsumerPoison` alert now reads the time of the newest dead letter from the database, through the new gauge `integration_consumer_newest_dead_timestamp_seconds`. Thus, a server restart does not hide a dead letter. The alert also fires for an event that ends because its lease expired, for example when the servers that handle it stop. It fires for 30 minutes after the newest dead letter, or until you replay it, and its label is `provider` instead of `kind`. The log record `integration.message.captured` reports such an event with the reason `lease-expired`. Before, that dead letter raised no alert and had no log record.
