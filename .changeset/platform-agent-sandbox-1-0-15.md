---
"hephaestus": patch
---

The agent-sandbox controller is now v1.0.15, on the one-host k3s platform and in the Helm chart. Its sandbox resources accept an optional storage retention setting and show more columns in `kubectl get -o wide`. The controller restarts once during the upgrade. On a managed cluster, the admin bundle of this release carries the updated sandbox resource definitions.
