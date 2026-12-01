---
"hephaestus": patch
---

After a restart or an upgrade, the server now continues to check failed GitHub webhook deliveries from where it stopped, instead of reading the past three days again. This ends the `HephaestusWebhookRedeliveryTruncated` alerts that frequent restarts caused on a busy GitHub App. The server also no longer asks GitHub to redeliver events that it does not read, such as discussion or project events that the App subscribes to. A new alert, `HephaestusWebhookRedeliveryPositionStale`, fires when these checks stop moving forward. The database upgrade applies by itself, with no action; the first check after it reads the past three days once.
