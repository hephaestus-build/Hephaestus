---
"hephaestus": patch
---

The `person_data.erasure.deferred` event now names, in `person_data.store`, the store whose own step met a busy lock. When the pass met a busy row outside every store, such as the request itself, the event names no store. Before, it named `inventory` or the last store. The `person_data.erasure.failed` and `person_data.erasure.retry_pending` events follow the same rule.
