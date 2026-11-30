#### 🔴 Stop every role before this release starts

- **When:** in the window
- **Action:** Scale every server role to zero, then start the new release.

A person erasure and a source erasure now hold a lock that a conversation's writes share. An older server takes no such lock, and a newer server no longer checks each erasure at the end of a turn. If both run at once, a turn on one server can store words that an erasure on the other has just removed.
