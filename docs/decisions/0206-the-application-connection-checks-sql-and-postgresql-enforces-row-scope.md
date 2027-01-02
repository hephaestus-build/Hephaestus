# ADR 0206: The application connection checks SQL and PostgreSQL enforces row scope

**Status:** Accepted
**Date:** 2027-01-01
**Authors:** Hephaestus maintainers
**Supersedes:** [ADR 0084](0084-every-statement-on-workspace-data-binds-its-workspace.md)

## Context

A repository can use Hibernate or call JDBC directly.
The Hibernate inspector could see only the SQL that a Hibernate session issued.
Neither the presence of a workspace parameter nor its name proves that the caller supplied the correct value.

## Decision drivers

- Refuse a query that omits its workspace before the driver receives it.
- Restrict each transaction to the rows that its owner can use.
- Keep one copy of each provider object that several workspaces share.

## Considered options

1. Keep the Hibernate inspector and forbid direct JDBC. This excludes JDBC repositories and leaves library calls outside the check.
2. Use row policies alone. A missing predicate can go unnoticed when the policy filters the result.
3. Check SQL at the application connection and apply row policies in PostgreSQL. This requires a transaction with a known owner and a common check for both clients.

## Decision

1. A workspace endpoint uses `@WorkspaceScopedController`. Check membership before access. Return 404 for an unknown workspace or a signed-in caller without access.
2. Declare the scope of each table in `TableScope`. A workspace owns each row of its workspace tables through a non-null `workspace_id`. Record the reason for a global or mixed scope.
3. Bind the organization and the applicable owner before the transaction. The application pool uses `row_security=off`. The transaction manager enables row policies and sets the scope for that transaction. PostgreSQL refuses a query that needs a policy outside that boundary. See [Organization binding](../contributor/workspace-context.mdx#organization-binding).
4. Write application queries in Spring Data repositories or in a class with `@Repository` and `JdbcClient`. Keep SQL out of controllers, services, event handlers and sync code. Configuration, schema infrastructure and the person-data boundary have separate rules.
5. After the table mappings load, `WorkspaceConnections` checks SQL from Hibernate and JDBC on the application pool. Liquibase uses a separate pool. The inspector rejects unknown statement forms and analysis failures. The connection accepts the specific commands that set or reset the lock timeout.
6. Resolve a mirror ID from a request through the workspace's monitored scope. An ID alone gives no access. Each tool resolves its own teams or groups. For other lookups outside provider adapters that take no workspace, record the source of the key in `mirror-row-lookups.txt`.
7. Name `workspace_id` in statements on workspace data. For a shared mirror, bind the workspace through a parameter. The inspector accepts a load or change by a complete key the caller already holds, including mapped collection keys. An insert target alone does not require a predicate. The inspector checks the source of an insert.
8. Give each deliberate cross-workspace read a reason on its method with `@WorkspaceAgnostic`. A type annotation opens no bypass. The method exemption affects the SQL inspector. PostgreSQL still applies the row policies of the transaction.

## Consequences

The application can reject a missing workspace before execution. A refusal increments `tenancy.violation.total`.
An analysis failure also increments `tenancy.parse_failure.total`.
The inspector cannot verify a parameter value or the origin of a key.
A comment or literal can contain the word `workspace_id`, and a predicate can refer to an unrelated table.
Review the scope of each join and test access with a second workspace.
Each shared mirror read adds the cost of the scope check.

## Confirmation

- `WorkspaceConnectionsTest` verifies that an unscoped JDBC query never reaches the driver.
- `WorkspaceStatementInspectorTest`, `TenancyCompositeKeyIntegrationTest` and `WorkspaceAgnosticAspectTest` check statement forms, keys and exemptions.
- `OrganizationBindingDatabaseTest` checks the transaction boundary even on empty tables.
- `WorkspaceTableColumnIntegrationTest` and `DataIsolationArchitectureTest` check the schema and mappings.
- `CodeQualityTest`, `DeclaredSqlArchTest` and `MirrorRowLookupArchTest` check SQL ownership and mirror lookups.
- `MultiTenancyArchitectureTest` checks controller declarations. Review and HTTP tests must verify the access decision on each route.

## Revisit trigger

Revisit this decision if a provider row differs by workspace, an application client bypasses the connection check, or an isolation test exposes a gap in either check.

## Sources

- [Hibernate StatementInspector](https://docs.hibernate.org/orm/7.2/javadocs/org/hibernate/resource/jdbc/spi/StatementInspector.html) defines the session boundary that excludes direct JDBC.
- [PostgreSQL row security policies](https://www.postgresql.org/docs/19/ddl-rowsecurity.html) explain why the application role gets an error with `row_security=off` when a policy would filter rows.

## Already priced and declined

- [Hibernate tenant IDs](0084-every-statement-on-workspace-data-binds-its-workspace.md#considered-options) cannot identify one owner for a shared mirror.
- [Row security for workspace data](0084-every-statement-on-workspace-data-binds-its-workspace.md#what-changed-and-why) previously lacked a common transaction boundary. The transaction manager now supplies it.
