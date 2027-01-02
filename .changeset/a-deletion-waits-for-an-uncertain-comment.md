---
"hephaestus": patch
---

The deletion of a workspace waits while Hephaestus writes a comment to the work. It no longer waits when Hephaestus does not know whether a comment arrived, so a closed workspace is erased at its date. Hephaestus looks for such a comment one time before it deletes the workspace. The audit log and the `workspace.purged` log record then say how many comments stayed unsettled. Comments that are already on the work stay there.
