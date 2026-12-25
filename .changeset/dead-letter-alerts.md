---
"hephaestus": patch
---

The `HephaestusInboxFailedEvent` alert now reads the time of the newest failed event from the database, through the new gauge `integration_inbox_newest_failed_timestamp_seconds`. Thus, a server restart does not hide a failed event. The alert fires until 6 hours after the newest failed event and ends a few minutes after you replay the recent ones. Its label is `provider` instead of `kind`.

The alert also fires for an event that ends because its lease expired, for example when the servers that handle it stop. The log record `integration.event.captured` reports that event with the reason `lease-expired`. Before, that failed event raised no alert and had no log record.
