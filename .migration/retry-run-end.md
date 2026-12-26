#### 🔴 Stop every role before the upgrade to shared run retries

- **When:** in the window
- **Action:** Stop all roles, apply the database migration and start the new roles. Install the updated alert rules.

An older server does not read or clear the time of the next try.
The new `HephaestusAgentRunEndDelayed` alert uses the time of the first failure on each open run.
