---
"hephaestus": patch
---

The `HephaestusConsumerPoison` alert now fires for the first provider event that becomes a dead letter after a server start. It also fires for an event that ends because the servers that handled it stopped. The log record `integration.message.captured` reports such an event with the reason `lease-expired`. Before, that dead letter raised no alert and had no log record.
