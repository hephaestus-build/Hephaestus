#### 🔴 Stop every role: erasure reads the copy record of feedback

- **When:** in the window
- **Action:** Stop every server and agent role before the migration runs, and start them on the new release only.

The release adds the person-data store `feedback_copied_identity`.
A server of the previous release fails an erasure request that names this store, so no server of the previous release may run beside this one.
