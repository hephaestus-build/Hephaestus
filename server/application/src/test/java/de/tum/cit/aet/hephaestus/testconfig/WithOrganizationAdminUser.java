package de.tum.cit.aet.hephaestus.testconfig;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.test.context.support.WithSecurityContext;
import org.springframework.security.test.context.support.WithSecurityContextFactory;

/** Signs in an administrator of the organization, who has no role in the instance. */
@Retention(RetentionPolicy.RUNTIME)
@WithSecurityContext(factory = WithOrganizationAdminUser.Factory.class)
public @interface WithOrganizationAdminUser {
    class Factory implements WithSecurityContextFactory<WithOrganizationAdminUser> {
        @Override
        public SecurityContext createSecurityContext(WithOrganizationAdminUser annotation) {
            return MockSecurityContextUtils.createSecurityContext(
                    "admin-user-id", new String[] {"organization_admin"}, "mock-jwt-token-for-organization-admin-user");
        }
    }
}
