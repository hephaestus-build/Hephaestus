package de.tum.cit.aet.hephaestus.workspace.context;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspace.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspace.authorization.RequireWorkspaceAdminMembership;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.method.HandlerMethod;

/** The route's authorization is read as Spring Security reads it: the method's own, else its class's. */
class ElevationRefusingRoutesTest extends BaseUnitTest {

    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    static class MembersOnly {
        public void read() {}

        @RequireAtLeastWorkspaceAdmin
        public void configure() {}
    }

    @PreAuthorize("@workspaceSecure.isMember()")
    static class AnyRole {
        public void read() {}

        @RequireWorkspaceAdminMembership
        public void readReviewRecords() {}
    }

    @Test
    void shouldRefuseOnARouteWhoseClassReadsTheCallersOwnMembership() {
        assertThat(ElevationRefusingRoutes.refuses(handler(new MembersOnly(), "read")))
                .isTrue();
    }

    @Test
    void shouldAcceptWhereTheMethodDeclaresItsOwnCheckThatAcceptsElevation() {
        assertThat(ElevationRefusingRoutes.refuses(handler(new MembersOnly(), "configure")))
                .isFalse();
    }

    @Test
    void shouldRefuseWhereTheMethodRequiresAnAdminMembershipOnAClassThatAcceptsElevation() {
        assertThat(ElevationRefusingRoutes.refuses(handler(new AnyRole(), "readReviewRecords")))
                .isTrue();
        assertThat(ElevationRefusingRoutes.refuses(handler(new AnyRole(), "read")))
                .isFalse();
    }

    private static HandlerMethod handler(Object bean, String method) {
        try {
            return new HandlerMethod(bean, bean.getClass().getMethod(method));
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }
}
