#### 🔴 Keep the backup from before the erased commits are marked

- **When:** before the window
- **Action:** Take the [backup before the upgrade](https://docs.hephaestus.build/admin/upgrade) and keep it until you are sure that you do not go back.

The migration marks the commits that it recognizes as emptied by an earlier erasure, and it removes the person's part from each commit that still names an erased person. A mark also removes what is left of the erased part. For the message, that is a body that an earlier release wrote back. For the author or the committer, that is the name and email of a contributor record of that role that links to nobody. If the migration removes the author or the committer, it also removes the other one if that has the same email and no link to another person. If the commit is linked to the erased person as author or co-author, the migration also deletes the file list. The migration also marks an older commit that has no message and no file list, or no committer. Such a commit can also come from an author who wrote no message or a provider that named no committer. The missing part then stays empty. The migration does not search for the commits of a person whose erasure is still running or stopped. That erasure removes their part.

The rollback stops at this step. To undo it, restore the verified backup from before the upgrade.
