# ADR 0084: Every statement on workspace data binds its workspace, and a shared mirror binds it through the monitored scope

**Status:** Superseded by [0206](0206-the-application-connection-checks-sql-and-postgresql-enforces-row-scope.md)
**Date:** 2026-11-10
**Authors:** Felix T.J. Dietrich

**Supersedes:** [ADR 0004](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0004-sql-layer-tenancy-via-statement-inspector.md), [ADR 0077](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0077-provider-mirrors-are-shared-and-the-monitored-scope-isolates-them.md)

**Relates to:** [ADR 0020](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0020-context-fabric-everything-is-an-integration.md): decision 9 names RLS as a target state. This ADR records the RLS position.

## Context

Two ADRs and five updates described workspace tenancy.
To learn what the guard checks at 1.0, a reader had to replay ADR 0004, its four updates, ADR 0077 and its update.
Some of that text no longer held. A named test never existed, and a limit was stated too narrowly.
This ADR states tenancy at 1.0 as rules.
[Workspace-scoped endpoints](../contributor/workspace-context.mdx) keeps the design, and [Database migration § Workspace column](../contributor/database-migration.mdx#workspace-column) keeps the schema rule.

Workspace authorization at the controller is the primary boundary.
The SQL check is the second line. It catches a statement that forgets its workspace.
Provider mirror rows are shared, so they cannot carry one workspace.

## Decision drivers

- A query that forgets its workspace fails in the test tier, not in production.
- One list says which tables are global, and adding to it is a reviewed security decision.
- A read that crosses workspaces names its reason on the method that does it.
- A mirror row exists once, however many workspaces monitor its repository.

## Considered options

1. **A Hibernate `StatementInspector` with method-level exemptions (chosen).** It sees every statement that Hibernate runs, native queries included. It reads SQL text with regular expressions, so it checks shape, not values.
2. **Hibernate `@TenantId` (discriminator multitenancy).** Each partitioned entity must hold one tenant id. A mirror row belongs to every workspace that monitors it, so it has no single tenant id.
3. **PostgreSQL row-level security (RLS).** It checks values at run time and denies by default. It is not the simpler way for us. The costs are listed under § What changed and why.

## Decision

1. **Every workspace-owned table carries a NOT NULL `workspace_id`** from its first migration. A table that belongs to no workspace is in `WorkspaceScopedTables.GLOBAL_TABLES` under a comment that gives the reason. Adding a table there is a security decision. A mixed-scope table has a nullable column, a recorded reason, and stays under the inspector.
   Enforced by: `WorkspaceTableColumnIntegrationTest#shouldCarryNotNullWorkspaceIdInEveryWorkspaceTable`, `WorkspaceScopedTablesParityTest#productionAndArchAllowlistsMatch` and `DataIsolationArchitectureTest#entitiesHaveWorkspaceRelationshipPath`.
2. **The provider mirror is shared.** The tables in `WorkspaceScopedTables.MIRROR_TABLES` keep one row for each provider object and no `workspace_id`. A workspace reaches a mirror row only through `repository_to_monitor` or `workspace.organization_id`.
   Enforced by: `WorkspaceTableColumnIntegrationTest#shouldCarryNotNullWorkspaceIdInEveryWorkspaceTable`, which also keeps each mirror table under the inspector.
3. **The inspector refuses a violation.** No setting can disable the check or let a violation through.
   Each violation counts in `tenancy.violation.total{table, mode}` and fires `HephaestusTenancyViolations`.
   Enforced by `TenancyConfigurationTest` and the promtool cases in `hephaestus-alerts.test.yml`.
4. **A statement on workspace data binds its workspace.** On a workspace-owned table, the inspector checks only that the statement names `workspace_id`. On a mirror table, it requires a bound predicate. That predicate is `workspace_id` equal to, in, or `= ANY` of a parameter, or `workspace.id = ?`. It is not under `NOT`, in a comment or in a string literal.
   Enforced by: the mirror cases of `WorkspaceStatementInspectorTest`, and `RepositoryMethodsTenancyIntegrationTest#shouldAcceptEveryDeclaredMethodWhenNoBypassIsOpen`.
5. **A load or a write by a key that the caller already holds passes.** Hibernate names the primary key and the keys of mapped collections. Only the owning side can clear a collection by its key.
   A mirror parent can scope a collection of mirror rows. A shared user cannot scope a collection by its author.
   Mirror reads also accept a provider ID. Commits accept a repository ID. Memberships accept an organization ID. Commit links accept a pull request ID.
   A list of bound keys and a complete composite key also pass. A join-table delete by both keys passes. An `OR` disqualifies each form. An INSERT passes.
   Enforced by: `WorkspaceStatementInspectorTest#hibernateEntityLoadByPkIsAllowed`, `#shouldAcceptALoadByTheCompleteCompositeKey`, `#pkPredicateDisjoinedWithOrStillEnforced`, and `TenancyCompositeKeyIntegrationTest`.
6. **An id that a request supplies for a mirror object resolves through the monitored scope before any load.** A query that takes the workspace resolves it this way.
   Enforced by: `MirrorRowLookupArchTest#shouldResolveASharedRowThroughTheWorkspaceOrNameTheOriginOfItsKey`, within the limits of the [update of 2026-12-22](#update--2026-12-22-the-build-lists-each-mirror-lookup-without-a-workspace).
7. **A read that crosses workspaces on purpose carries `@WorkspaceAgnostic("<reason>")` on its method.** The reason names the caller that needs every workspace. A marker on a type opens no bypass.
   Enforced by: `WorkspaceAgnosticAspectTest#shouldOpenNoBypassForAMarkerOnTheType` and `#shouldOpenTheBypassOnlyWhileAMarkedMethodRuns`. The compiler requires the reason.
8. **SQL lives in repository methods.** Spring JDBC is allowed only in `core.database`, in configuration and at the person-data boundary.
   Enforced by: `CodeQualityTest#rawSqlLivesInRepositories`.
9. **Every workspace endpoint is a `@WorkspaceScopedController`.** Its filter resolves the slug before the controller runs. For a signed-in account, an unknown slug and a non-member get the same 404. Thus nobody can probe which workspaces exist. An object of another workspace answers 404.
   Enforced by: `WorkspaceScopedControllerIntegrationTest`, `CrossTenantIsolationIntegrationTest#shouldAnswerNotFoundWhenNonMemberCallsScopedEndpoint` and `CrossTenantIsolationIntegrationTest` for each domain. `MultiTenancyArchitectureTest#dataEndpointsReceiveWorkspaceContext` checks the annotation by name only. No test calls every endpoint across workspaces.
10. **An unknown statement or a failed analysis stops the query.** The inspector counts each analysis failure in `tenancy.parse_failure.total`.
    Enforced by `WorkspaceStatementInspectorTest#shouldCountEveryRefusalOfAnUnrecognizedStatement`.

### Limits

The inspector checks the shape of the text. These shapes pass, and authorization and review cover them:

- The inspector cannot tell how the caller obtained a key or which workspace may read a provider object.
- A key-anchored load does not check the other tables that it joins.
- On a workspace-owned table, `workspace_id` anywhere passes, also in `<>`, a comment or a literal.
- A bound predicate on an unrelated table passes, and a disjunction can widen a bound predicate.
- The inspector does not see a statement outside Hibernate (rule 8).

## What changed, and why

- **`@TenantId` is dropped, not deferred.** ADR 0004 filed it as a follow-up. Hibernate's discriminator approach needs a tenant id on each partitioned entity, which it fills on persist. A shared mirror row has no single workspace (rule 2), so the follow-up cannot work.
- **Row security covers selected tables.** The account and audience policies do not cover all workspace data. `SET LOCAL` has effect only inside a transaction. A session-level setting persists on a pooled connection after the request. A policy on a mirror table would need a subquery on the monitored scope for each row. Each method-level exemption needs its own bypass. Foreign-key checks bypass RLS. The application role already has no `BYPASSRLS` (`DatabaseRolesDatabaseTest#shouldHoldTheApplicationRoleToRowLevelSecurityWhenATableEnablesIt`). This keeps a later move cheap.
- **`CrossWorkspaceIsolationTest` never existed.** ADR 0004 named it as the controller-layer counterpart. Rule 9 names the tests that exist.
- **Rule 6 had no ArchUnit rule until 2026-12-22.** ADR 0077 promised one.
- Rules 3, 5 and 7 fold in the four updates of ADR 0004 and the update of ADR 0077.

## Consequences

- Good: a statement that forgets its workspace fails in the integration tier. That tier runs as `hephaestus_app`, the production database role.
- Good: a mirror row is stored and synced once, however many workspaces monitor it.
- Good: each read that crosses workspaces names its reason where it happens, and review sees each new one.
- Bad: the inspector checks text. The limits above pass, so authorization stays the boundary that must hold.
- Bad: a mirror read must join the monitored scope, which adds a join to each read.
- Bad: without a row policy, the database cannot check which workspace a query reads.

## Confirmation

Each rule above names its test or gate.
`DataIsolationArchitectureTest` checks entity mapping and allowlists. It does not check SQL. The runtime guard is the inspector with `RepositoryMethodsTenancyIntegrationTest`.
The endpoint sweep of rule 9 is not enforced. Code review catches it.

## Revisit trigger

- A mirror table needs data that differs for each workspace.
- A cross-workspace leak ships through one of the limits above.
- `tenancy.parse_failure.total` is not zero in production.
- Spring JDBC spreads past the places that rule 8 allows. Then price RLS on the NOT NULL `workspace_id` tables again.

## Sources

- PostgreSQL 18, [Row Security Policies](https://www.postgresql.org/docs/18/ddl-rowsecurity.html) and [SET](https://www.postgresql.org/docs/18/sql-set.html). "If no policy exists for the table, a default-deny policy is used." Owners "normally bypass row security". Foreign-key checks "always bypass row security". `SET LOCAL` outside a transaction "has no effect". These are the costs of option 3.
- Hibernate ORM 7.0, [Multitenancy](https://raw.githubusercontent.com/hibernate/hibernate-orm/7.0/documentation/src/main/asciidoc/userguide/chapters/multitenancy/MultiTenancy.adoc) and [`@TenantId`](https://docs.hibernate.org/orm/7.0/javadocs/org/hibernate/annotations/TenantId.html). "Each entity representing partitioned data must declare a field annotated `@TenantId`." This is why option 2 cannot hold a shared mirror.
- OWASP, [Multi-Tenant Application Security Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Multi_Tenant_Security_Cheat_Sheet.html). "Treat client-supplied tenant identifiers as selectors only" supports rule 9. "Never assume a newly borrowed connection has the correct setting" is the pooling cost of RLS.

## Already priced and declined

- [ADR 0004](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0004-sql-layer-tenancy-via-statement-inspector.md#considered-options): native `@TenantId` after a denormalization epic.
- [ADR 0004](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0004-sql-layer-tenancy-via-statement-inspector.md#considered-options): a `@TenantId` and inspector hybrid.
- [ADR 0004](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0004-sql-layer-tenancy-via-statement-inspector.md#considered-options): Hibernate `@Filter` and `@FilterDef`.
- [ADR 0004](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0004-sql-layer-tenancy-via-statement-inspector.md#decision): JSqlParser, which activates Spring Data's query enhancer and breaks boot.
- [ADR 0004](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0004-sql-layer-tenancy-via-statement-inspector.md#consequences): `log` as the production mode.
- [ADR 0004](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0004-sql-layer-tenancy-via-statement-inspector.md#consequences) and [ADR 0077](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0077-provider-mirrors-are-shared-and-the-monitored-scope-isolates-them.md#update--2026-11-05-a-type-level-marker-opens-no-bypass): `@WorkspaceAgnostic` on a type as a bypass.
- [ADR 0077](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0077-provider-mirrors-are-shared-and-the-monitored-scope-isolates-them.md#context): a copy of each mirror row for each workspace that monitors it.
- [ADR 0077](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0077-provider-mirrors-are-shared-and-the-monitored-scope-isolates-them.md#context): any mention of `workspace_id` as proof for a mirror read.

## Update — 2026-11-24: Unsupported SQL forms count as violations

Rule 10 let an unknown form or a failed analysis run.
The inspector now reports these conditions as violations.
An analysis failure increments `tenancy.parse_failure.total` when the inspector analyzes the statement.
The inspector increments `tenancy.violation.total` once for each unguarded table.
It uses `table=unknown` when it cannot identify a table.
This makes a statement that escapes the inspector's text checks visible before it can read workspace data.

The supported forms start with SELECT, WITH, INSERT INTO, UPDATE or DELETE FROM, after any leading comments.
A statement that starts with a parenthesis is outside these forms.
Rule 5 still permits inserts of bound values.
For a statement that starts with INSERT INTO, the inspector checks its reads without treating the target column list as proof of scope.

The existing workspace-column check still has limits.
An INSERT after WITH is checked as part of the whole statement.
A column name in its target list or in an ON CONFLICT or RETURNING clause can satisfy the text check.
The workspace authorization checks and the mirror's bound predicate still apply.

`WorkspaceStatementInspectorTest` checks the supported forms, inserts that read a workspace table, analysis failures and the refusal counter.

## Update — 2026-12-22: The build lists each mirror lookup without a workspace

Rule 6 was not enforced.
`WorkspaceMirror` now resolves an ID of a team, a repository or a label from a request.
It answers empty for an ID outside the workspace, as for an unknown ID.

`MirrorRowLookupArchTest` finds a call to a repository of a mirror entity whose method takes no workspace.
It also finds `EntityManager.find` and `getReference` with a mirror entity.
`mirror-row-lookups.txt` lists each such call outside `WorkspaceMirror` and the provider adapters, with the origin of its key.
A call from a method that has no line for that lookup fails the build.
Its author resolves the ID with `WorkspaceMirror` or lists the call with a reason.

The test does not check that a listed reason is true, or that a query uses the workspace that its method takes. Review checks both.
It does not see a query that a class builds itself, or a walk from one row to another.
It passes over `work.scm.github` and `work.scm.gitlab`, which key on what the provider sent, and refuses a workspace endpoint there.

## Update — 2026-12-31: Each tool resolves its own teams and groups

`WorkspaceMirror` is gone.
The queries of `GitHubPlaceRepository` and `GitLabPlaceRepository` start from the organizations or groups that the workspace connected.
An ID outside the workspace is not in their answer.
`mirror-row-lookups.txt` lists each call outside the provider adapters whose method takes no workspace.
