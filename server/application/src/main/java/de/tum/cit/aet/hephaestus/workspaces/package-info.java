/**
 * Workspace module — multi-tenancy root: workspace lifecycle, membership, context filter, scoped
 * HTTP routing, work.spi adapters.
 *
 * <p>The aggregate roots ({@code Workspace}, {@code Membership}) and the membership service live in
 * the implicit root API. Sub-packages expose narrow {@link
 * org.springframework.modulith.NamedInterface} contracts: {@code context} (tenancy ThreadLocal +
 * scoped controllers), {@code authorization} (method-security annotations), {@code settings}
 * (per-team overrides), {@code spi} (workspace-lifecycle inversion points).
 *
 * <p>Lifecycle events consumed cross-module live in {@code workspaces.event} (e.g., {@code
 * WorkspacesInitializedEvent}) — placing them in either feature module would form a cycle with
 * {@code work.scm} (workspace adapters already implement work.spi ports).
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Workspaces",
        allowedDependencies = {
            "accounts::access",
            "accounts::audited",
            "accounts::auth-dto",
            "accounts::auth-ratelimit",
            "accounts::auth-reference",
            "accounts::auth-spi",
            "accounts::people",
            "accounts::auth-types",
            "accounts::auth-validation",
            "accounts::authority",
            "accounts::authority-spi",
            "accounts::config-audit-spi",
            "accounts::current-account",
            "accounts::event",
            "accounts::identity",
            "accounts::installed-client-kinds",
            "accounts::mcp-spi",
            "accounts::person-data",
            "platform::counts",
            "platform::errors",
            "platform::evaluation",
            "platform::logging",
            "platform::metric-names",
            "platform::persistence",
            "platform::runtime",
            "platform::security",
            "platform::tenancy",
            "platform::time",
            "platform::web",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.workspaces;
