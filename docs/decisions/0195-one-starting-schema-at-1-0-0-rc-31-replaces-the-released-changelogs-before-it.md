# ADR 0195: One starting schema at 1.0.0-rc.31 replaces the released changelogs before it

**Status:** Accepted
**Date:** 2026-12-23
**Authors:** Felix T.J. Dietrich

**Amends:** [ADR 0096](0096-1-0-is-one-stopped-cutover-from-1-0-0-rc-1-and-keeps-nothing-for-0-x.md) (rules 2 and 5)

## Context

A new database ran the baseline of 1.0.0-rc.1 and then each of the 353 changelogs up to 1.0.0-rc.31.
These files held 2.7 MB of XML. The baseline and the files built and changed many objects that no longer exist.
Each server test that needs its own database, each fresh installation and each start of a test server read and ran them.

The upgrade floor is 1.0.0-rc.31, the release in production. The migrate run refuses an older database.
Thus, no supported database can still need one of these change sets.

## Decision drivers

- A database on 1.0.0-rc.31 or later must run nothing again, and its operator must do nothing.
- A fresh installation must have the same schema and first rows as an upgraded one.
- The rule that released history never changes must hold again from the next release on.

## Considered options

1. **One starting schema that carries the identity of the newest replaced change set (chosen).** Liquibase then sees one change set that such a database has already run. It needs no Java and no extra step.
2. **A starting schema with a new identity, and code that records it on an existing database.** 1.0.0-rc.2 did this with a synchronization. That code must check the schema before it records anything, and it must stay until every database has it.
3. **Keep the files.** Every new database pays for them again, and each check of the changelog reads them.

## Decision

1. **`db/changelog/1.0.0/baseline.xml` builds the schema and the first rows of 1.0.0-rc.31 in one change set.** It replaces the baseline of 1.0.0-rc.1 and the 353 files up to `20261218161002`.
2. **The change set has the author, id and file name of the newest change set of 1.0.0-rc.31.** Its `validCheckSum` is `ANY`, because an upgraded database holds the checksum of the replaced one. The audit triggers stay in their own change set, `1.0.0-audit`, which only the `prod` context runs.
3. **`master.xml` refuses every other history.** The database must be empty or must have that change set. The [upgrade floor](../contributor/database-migration.mdx#the-10-baseline) gives the same answer earlier in the migrate run.
4. **The changelogs after 1.0.0-rc.31 stay.** Staging ran them. Decision 5 names the one whose rollback changed.
5. **This is the only replacement before 1.0.0.** The immutability guard accepts it only for the exact content of the earlier baseline. A later replacement needs a new ADR. One changelog after 1.0.0-rc.31, `20261223214503`, named a replaced change set in its rollback. It now holds those statements itself.

The Java change classes that only the removed files named are gone too.

## Consequences

- Good: a new database runs one file and the changelogs after it. On one machine, the same test created and dumped six new databases in 16 seconds instead of 76.
- Good: an operator on 1.0.0-rc.31 or later sees no difference.
- Bad: a database older than 1.0.0-rc.31 needs 1.0.0-rc.31 first. The refusal names that release.
- Bad: the reason for an old object is in the Git history of the removed files, not in the tree.

## Confirmation

- Before the files went, both ways ran on empty databases in the `dev` and `prod` contexts. `pg_dump` gave the same objects, owners, grants, policies and rows. Only the form of some conditions differed, because PostgreSQL prints `ARRAY[...]::text[]` in another form when it reads its own text again. The schema fingerprint does not contain that difference.
- `release-upgrade.yml` upgrades a real 1.0.0-rc.31 database and compares its schema fingerprint with a fresh installation.
- `UpgradeFloorDatabaseTest` fails if a database with that change set and another checksum runs the starting schema again, or if an older database is accepted.
- `LiquibaseBaselineIntegrationTest` fails if the first rows change or if `master.xml` accepts another history.
- `check-changelog-immutability.ts` fails if a released file changes in any other way.

## Revisit trigger

A chain of released changelogs is again slow enough to matter for a new database.

## Sources

- Liquibase, [changeset](https://docs.liquibase.com/concepts/changelogs/changeset.html): a change set is identified by its author, id and file path, and `logicalFilePath` replaces the path.
- Liquibase, [changeset checksums](https://docs.liquibase.com/concepts/changelogs/changeset-checksums.html): `validCheckSum` with `ANY` accepts every stored checksum.
