---
"hephaestus": minor
---

The agent-sandbox controller now routes each Service to Pods with the matching Sandbox UID. The controller hands over its lease during the upgrade.

**Operators:** If your cluster excludes sandbox labels from Cilium identities, add the sandbox UID exclusion before the upgrade. Update any custom client that expects one selector requirement.
