package de.tum.cit.aet.hephaestus.accounts.account.access;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.security.access.prepost.PreAuthorize;

/**
 * Requires one of the two roles and the configured authentication assurance. The handler answers each role with its own
 * records only: an instance admin does not read the records of the organization.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@PreAuthorize("hasAnyAuthority('organization_admin', 'app_admin')")
@AdminAccess(AdminAccess.Scope.ORGANIZATION)
public @interface RequireOrganizationOrInstanceAdmin {}
