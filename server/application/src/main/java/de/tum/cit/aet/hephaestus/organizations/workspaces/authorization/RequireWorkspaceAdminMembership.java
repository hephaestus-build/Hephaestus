package de.tum.cit.aet.hephaestus.organizations.workspaces.authorization;

import de.tum.cit.aet.hephaestus.accounts.account.access.AdminAccess;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.security.access.prepost.PreAuthorize;

/**
 * Requires an admin or owner membership that the caller holds in the current workspace. Instance-admin elevation does
 * not count, and neither does an instance admin's own plain membership. For staff reads of review records about a
 * person's work: elevation keeps configuration, membership repair and content-free diagnostics (ADR 0164, amendment of
 * 2026-12-06).
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@AdminAccess(AdminAccess.Scope.WORKSPACE)
@PreAuthorize("@workspaceSecure.isAdminWithoutElevation()")
public @interface RequireWorkspaceAdminMembership {}
