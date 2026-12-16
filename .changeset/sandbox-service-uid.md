---
"hephaestus": minor
---

The agent-sandbox controller now routes each Service to Pods with the matching Sandbox UID. The old controller stops before the new one starts.

**Operators:** If your cluster excludes sandbox labels from Cilium identities, add the sandbox UID exclusion before the upgrade. Update any custom client that expects one selector requirement.
