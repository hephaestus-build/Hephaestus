package de.tum.cit.aet.hephaestus.accounts.account.access;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.security.access.prepost.PreAuthorize;

/** Requires the organization admin role and its configured authentication assurance. */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@PreAuthorize("hasAuthority('organization_admin')")
@AdminAccess(AdminAccess.Scope.ORGANIZATION)
public @interface RequireOrganizationAdmin {}
