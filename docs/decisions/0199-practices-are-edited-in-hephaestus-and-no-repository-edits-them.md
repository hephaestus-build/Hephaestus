# ADR 0199: Practices are edited in Hephaestus, and no repository edits them

**Status:** Accepted
**Date:** 2026-12-24
**Authors:** Hephaestus maintainers

**Amends:** [ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md) (decisions 2 to 5 end; its other decisions hold), [ADR 0110](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md) (practice text from a repository, and two tools)

## Context

ADR 0118 gave a workspace two places to edit a practice: Hephaestus, and one practice repository.
Every action on a practice then had to ask which place edits it: the practice editor, the catalog, the practice groups, the MCP tools and the reviews.
Since then, an MCP client can save a practice folder as a draft, try it on real work and propose a change for an admin to put in use.
So a team can already write practices with its own tools, without a second place that holds them.

## Decision drivers

- A practice says in one place what it holds and who can change it.
- Practices stay programmable: scripts, guides, visuals and questions.
- No practice, version, state, feedback mode or observation is lost.

## Considered options

1. **Hephaestus only (chosen).** A team that kept its practices in a repository loses the review of a practice change in a pull request, and the change that a merge brings.
2. **Keep the practice repository.** Each new action on a practice needs a second behavior, a refusal and its words in the web app, the API and MCP.
3. **Keep the sync, and make every practice editable.** The next sync then replaces an edit from the web app, or it must merge two texts.

## Decision

1. **A practice is written, changed and put in use in Hephaestus:** in the web app, or by the MCP client of an admin. No repository changes a practice.
2. **A practice file is a format, not a place.** The download, the check of a folder and a draft from an MCP client use it, as ADR 0118 decision 1 defines it.
3. **The upgrade makes each practice from a repository an ordinary practice.** It keeps its current version, state, feedback mode, position and history. A practice that a sync retired still has Reviewed by Nobody. The configuration history gets one entry for each of these practices.
4. **A version keeps the commit that it was read at,** and the history shows it. No new version has one.
5. **The stored settings and sync reports stay until a later release drops their table.** Nothing reads them. The purge of a workspace deletes its row.

## Consequences

- Good: one set of rules for who can change a practice, and no recent sign-in for the place where it is edited.
- Good: nobody who can only merge into a branch can change what reviews judge.
- Bad: a team can no longer change its practices through pull requests. To change many at once, an admin uses an MCP client.
- Bad: a script that calls the routes under `/practice-repository`, or a client that calls the two tools, gets an error.

## Confirmation

`PracticesLiveInHephaestusMigrationTest` fails when the upgrade changes a version, state, feedback mode or position of a practice, or loses a stored setting (decisions 3 to 5).
`PracticeWorkspacePurgeContributorIntegrationTest` fails when the purge of a workspace leaves its stored setting (decision 5).
Not enforced: a reviewer rejects a diff that lets a repository change a practice (decision 1).

## Revisit trigger

Teams ask to review practice changes in pull requests, and an MCP client does not meet that need.

## Sources

- [Martin Fowler, Yagni](https://martinfowler.com/bliki/Yagni.html): a feature has a "cost of carry", because its code makes the software "harder to modify and debug". Option 2 pays that cost with each new action on a practice.
- [Grafana, Provision Grafana](https://grafana.com/docs/grafana/latest/administration/provisioning/): a dashboard from files is either read-only in the web app, or the next change of the files overwrites the edit. A second place to edit has one of these two costs, so options 2 and 3 do not avoid both.

## Update — 2026-12-27: the same release drops the table of the stored settings

The release that ends the use of the table also drops it, with its rows. This changes decision 5.
That release already stops every role for its upgrade, so no server of the previous release runs on the new schema.
Nothing reads the rows, and the entry of decision 3 records which practices a repository edited.
To get the rows back, an operator restores the database backup from before the upgrade.
`PracticesLiveInHephaestusMigrationTest` and `PracticeWorkspacePurgeContributorIntegrationTest` no longer check a stored setting.
