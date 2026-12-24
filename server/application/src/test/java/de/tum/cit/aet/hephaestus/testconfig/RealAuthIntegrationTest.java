package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.auth.jwt.JwtSigningKeyService;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * For a test whose people sign in as in production: a real session token, which the decoder of the product checks. It
 * runs in the application of every other test, where only a token of {@link TestSecurityConfig} is a mock.
 */
public abstract class RealAuthIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private JwtSigningKeyService signingKeyService;

    @BeforeEach
    void cleanDatabase() {
        databaseTestUtils.cleanDatabase();
        signingKeyService.ensureActiveKey();
    }
}
