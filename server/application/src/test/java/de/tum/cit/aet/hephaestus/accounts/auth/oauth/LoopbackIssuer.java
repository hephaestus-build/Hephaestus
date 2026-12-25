package de.tum.cit.aet.hephaestus.accounts.auth.oauth;

import de.tum.cit.aet.hephaestus.platform.security.ScmEgressProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.mock.env.MockEnvironment;

/** Lets the application reach one test issuer on loopback: its port, and no other loopback address. */
@TestConfiguration(proxyBeanMethods = false)
public class LoopbackIssuer {

    /** Runs as long as the application, whose tests make a realm of it for each provider. */
    static final TestIssuer IDP = TestIssuer.start();

    @Bean
    @Primary
    static ScmServerEndpointPolicy loopbackIssuerEndpoints(ScmEgressProperties egress) {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("e2e");
        environment.setProperty("hephaestus.e2e.scm-origin", IDP.origin());
        return new ScmServerEndpointPolicy(environment, egress);
    }
}
