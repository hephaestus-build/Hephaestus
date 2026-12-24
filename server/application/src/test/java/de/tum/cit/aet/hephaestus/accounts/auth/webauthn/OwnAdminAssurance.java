package de.tum.cit.aet.hephaestus.accounts.auth.webauthn;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.metrics.AuthMetrics;
import de.tum.cit.aet.hephaestus.accounts.auth.stepup.RecentSignInPolicy;
import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import java.time.Clock;
import org.springframework.context.ApplicationContext;

/** What the instance asks of an admin, set for the running test only: the tests beside it keep the test profile's. */
public final class OwnAdminAssurance {

    private OwnAdminAssurance() {}

    /** As with {@code hephaestus.auth.passkeys.instance-admin-required=true}. */
    public static void requirePasskeyOfInstanceAdmins(ApplicationContext beans) {
        usePasskeyPolicy(beans, false, beans.getBean(AuthProperties.class));
    }

    /** As with {@code hephaestus.auth.assurance-enforced=false}, although the instance asks every admin for a passkey. */
    static void suspend(ApplicationContext beans) {
        AuthProperties suspended = AuthPropertiesFixture.withoutAssurance();
        usePasskeyPolicy(beans, true, suspended);
        OwnDoubles.use(
                beans.getBean(RecentSignInPolicy.class),
                new RecentSignInPolicy(
                        suspended,
                        beans.getBean(AuthEventLogger.class),
                        beans.getBean(AuthMetrics.class),
                        beans.getBean(Clock.class)));
    }

    private static void usePasskeyPolicy(ApplicationContext beans, boolean ofWorkspaceAdmins, AuthProperties auth) {
        PasskeyProperties shared = beans.getBean(PasskeyProperties.class);
        OwnDoubles.use(
                beans.getBean(PasskeyAssurancePolicy.class),
                new PasskeyAssurancePolicy(
                        new PasskeyProperties(
                                true, ofWorkspaceAdmins, shared.rpId(), shared.allowedOrigins(), shared.adminMaxAge()),
                        beans.getBean(AccountRepository.class),
                        auth,
                        beans.getBean(Clock.class),
                        beans.getBean(PasskeySecurityEvents.class)));
    }
}
