package de.tum.cit.aet.hephaestus.organizations.workspaces.authorization;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.security.access.prepost.PreAuthorize;

/**
 * Requires an account that the creation policy lets create a workspace, before it is asked to sign in again.
 *
 * <p>It declares no {@code AdminAccess} scope, because the policy decides whether creation is administrative. The
 * handler must call {@code NewWorkspaces.requireCreationPasskey()}, which asks for the passkey that the policy needs.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@PreAuthorize("isAuthenticated() and @workspaceSecure.canCreate()")
public @interface RequireWorkspaceCreation {}
