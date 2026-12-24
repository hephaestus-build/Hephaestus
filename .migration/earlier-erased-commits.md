#### 🔴 Keep the backup from before the erased commits are marked

- **When:** before the window
- **Action:** Take the [backup before the upgrade](https://docs.hephaestus.build/admin/upgrade) and keep it until you are sure that you do not go back.

The migration marks the commits that it recognizes as emptied by an earlier erasure, and it removes the person's part from each commit that still names an erased person. A mark also removes what is left of the erased part. For the message, that is a body that an earlier release wrote back. For the author or the committer, that is the name and email of a contributor record of that role that links to nobody, and the login of the signer. If the author and the committer have the same email and one of them is linked to the erased person, the other goes too, unless it is linked to another person. If the commit is linked to the erased person as author or co-author, the migration also deletes the file list. The migration does not search for the commits of a person whose erasure is still running or stopped. That erasure removes their part. The migration logs how many commits and file rows it changes.

The rollback stops at this step. To undo it, restore the verified backup from before the upgrade.
