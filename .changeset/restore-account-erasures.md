---
"hephaestus": patch
---

An erasure recovery after a database restore now erases an account again without an administrator, as the account's own deletion did. A delivered copy no longer stops the recovery. The erasure waits for an administrator to remove it, as a live erasure does, and the completion record counts it. An account or a provider that the restored database lacks no longer stops the recovery either. A stopped erasure that the recovery resumes first finds the person's data again, as Resume does. Data that matched the person after the erasure started is then erased too.
