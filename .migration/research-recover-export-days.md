#### 🔴 Check missing research releases before you resume exports

- **When:** after the upgrade
- **Action:** If recovery reported `COMPLETED_WITH_UNKNOWN_RELEASES`, check the dataset IDs in the recovery log with the research steward.

The server reserves the days of each missing release in its workspace. For older journal entries without dates, it reserves every day through the day after release. The extra day covers a release that crossed UTC midnight.

For recoveries before the server kept reservations, keep exports stopped in those workspaces until you can exclude every day of each missing release. Recovery cannot restore the link to participants. Check outstanding removals with the research steward.
