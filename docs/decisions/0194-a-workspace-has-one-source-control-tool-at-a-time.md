# ADR 0194: A workspace has one source-control tool at a time

**Status:** Superseded by [0204](0204-each-code-import-belongs-to-one-connection.md)
**Date:** 2026-12-22
**Authors:** Hephaestus maintainers

**Builds on:** [ADR 0095](0095-one-adapter-for-each-provider-behind-a-vendor-neutral-spi.md) (one adapter for each provider)

## Context

A database index allows one active GitHub or GitLab connection for each workspace.
No document said that this is a choice, so a reader could not tell a product rule from an old shape.
Many classes ask where the work of a workspace comes from, and they name no connection.

## Decision drivers

- A forgotten place that mixes two tools gives no error. It shows work to the wrong people, or puts feedback in the wrong place.
- A team can move from one tool to the other.
- An instance connects one GitLab server ([Connect GitLab](../admin/connect-gitlab.mdx)).

## Considered options

1. **One source-control tool at a time.** A team with code on GitHub and on GitLab needs two workspaces, and each person has a practice page in both. **Chosen.**
2. **Several tools in one workspace.** One workspace shows all work of a team. Each class that asks for the source must name its connection. The monitored repositories need the connection in a migration. A disconnect must erase the data of one connection and not of the workspace.

## Decision

1. A workspace has at most one active connection to a source-control tool.
2. To change the tool, an admin disconnects the first tool. The disconnect erases the work synced from it and the feedback about that work.
3. A new source-control tool joins the predicate of `uq_connection_one_active_scm_per_workspace` in the migration that adds it.
4. New code that reads the source of a workspace takes the connection, not only the workspace.

## Consequences

- Good: "where does this work come from?" has one answer in each workspace.
- Good: rule 4 makes option 2 cheaper each time a class changes.
- Bad: a team with code on both tools cannot see its work in one workspace.
- Bad: a change of the tool loses the history in Hephaestus.

## Confirmation

`SourceControlConnectionUniquenessDatabaseTest` fails if the migrated database accepts a second active source-control connection in one workspace.
Rules 3 and 4 are not enforced. The review of a new adapter catches the first, and the review of a new read catches the second.

## Revisit trigger

A team that uses Hephaestus has active code on both GitHub and GitLab and asks for one workspace.

## Sources

- [PostgreSQL: Partial Indexes](https://www.postgresql.org/docs/current/indexes-partial.html): a unique partial index enforces uniqueness only among the rows of its predicate, so ended connections stay and two parallel requests cannot both connect.
