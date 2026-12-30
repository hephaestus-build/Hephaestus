#### 🔴 Check who leaves when you disconnect the connection that supplies members

- **When:** before the window, after the upgrade
- **Action:** Before the window, tell workspace admins that a disconnect ends memberships from now on. After the upgrade, create a new invitation link where the upgrade deleted one.

The upgrade deletes each invitation link that an active connection with a member list had blocked, because links now work beside such a connection.
The log of the migration Job shows how many links it deleted.

After the upgrade, a disconnect of the connection that supplies the members ends the memberships that only this connection gave.
In the previous release, these people stayed members.
Owners stay, and so does everyone who joins with an invitation link after the upgrade.
