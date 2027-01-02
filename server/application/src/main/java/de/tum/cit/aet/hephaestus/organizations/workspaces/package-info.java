/**
 * Workspace module — multi-tenancy root: workspace lifecycle, membership, context filter, scoped
 * HTTP routing.
 *
 * <p>The aggregate roots ({@code Workspace}, {@code Membership}) and the membership service live in
 * the implicit root API. Sub-packages expose narrow {@link
 * org.springframework.modulith.NamedInterface} contracts: {@code context} (tenancy ThreadLocal +
 * scoped controllers), {@code authorization} (method-security annotations), {@code contract}
 * (lifecycle events, purge guards and cleanup).
 *
 * <p>{@code organizations.workspaces.event} holds the events that no feature module can own without a dependency cycle.
 */
@org.springframework.modulith.NamedInterface("workspaces")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.organizations.workspaces;
