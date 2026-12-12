#### 🔴 Stop every role: unfinished person erasures run their installation step again

- **When:** in the window
- **Action:** Stop every server and agent role before the migration runs, and start them on the new release only.

The migration changes the stored selections and receipts of person erasures that are not complete.
A server of the previous release could run such an erasure during the migration and undo the change, so no server of the previous release may run beside this one.
