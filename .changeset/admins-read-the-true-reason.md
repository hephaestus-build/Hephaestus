---
"hephaestus": minor
---

Workspace admins now read the real reason when Hephaestus did not review something, for example that the developer’s AI choice does not allow a review. The **Members** tab of **People** shows who chose to hide from the public activity page, and the Slack page lists the people who opted out and counts the messages of each channel. The Mentor tells you plainly why your own work is missing when it knows the reason. Your conversation with the Mentor, your goals and your plans stay private.

**Hephaestus in numbers** shows three current totals instead of half-year releases: workspaces, developers whose work was reviewed, and reviewed work. It shows them from 5 developers on. The switch works at once in both directions, and nobody withdraws single figures any more.

**Not the employer of the people who use this server** is gone from **Instance settings**, with the sentence that it put into User settings.

**Operators:** Stop every role and verify the backup before the migration. The migration deletes earlier support shares, the stored half-years of **Hephaestus in numbers** with their withdrawals, and the declaration about the employer. The alert `HephaestusUsageReleaseFailing` and the metrics `practice_usage_releases_total` and `practice_usage_release_runs_total` are gone. The server now ignores the headers `X-User-View-Workspace` and `X-User-View-Account` of the removed **View as user**, so a request that carries them no longer gets an error.
