#### 🔴 Keep the backup from before commits without a message are marked

- **When:** before the window
- **Action:** Take the [backup before the upgrade](https://docs.hephaestus.build/admin/upgrade) and keep it until you are sure that you do not go back.

The migration marks each older commit that has no message and no file list, or no committer. An earlier erasure leaves such a commit. An author who wrote no message, or a provider that named no committer, can also leave one. A GitLab commit from a push that waits for its committer gets no mark for it. The missing part of a marked commit stays empty.

The rollback stops at this step. To undo it, restore the verified backup from before the upgrade.
