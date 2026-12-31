---
"hephaestus": patch
---

An upgrade now gives the runtime Pod up to six minutes to finish the model requests in flight.
If no request is in flight, the engine stops without this wait.
Kubernetes stops the executor container after the engine, and restarts an engine that no longer answers.
If you select runtime metrics yourself, read the restarts of `executor` from `kube_pod_init_container_status_restarts_total`.
