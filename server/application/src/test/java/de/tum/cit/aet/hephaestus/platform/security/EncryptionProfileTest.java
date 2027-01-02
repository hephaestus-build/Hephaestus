package de.tum.cit.aet.hephaestus.platform.security;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;

@ParameterizedClass
@ValueSource(strings = {"test", "nonprod", "prod", "prod,webhook"})
class EncryptionProfileTest extends BaseUnitTest {

    private static final String SYSTEM_KEY = "profileTestSystemKeyNotForUse001";
    private static final String CREDENTIAL_KEY = "profileTestCredentialKeyNotUse01";

    private final String profile;

    EncryptionProfileTest(String profile) {
        this.profile = profile;
    }

    private ApplicationContextRunner runner(@Nullable String systemKey, @Nullable String credentialKey) {
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues("spring.config.import=", "spring.profiles.active=" + profile)
                .withBean(
                        SecurityProperties.class,
                        () -> new SecurityProperties(systemKey, credentialKey, 1, null, null, false, 100, null, false))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withUserConfiguration(SystemSecrets.class, CredentialBundleConverter.class);
    }

    @Test
    void shouldStartInEveryProfileWithBothKeys() {
        runner(SYSTEM_KEY, CREDENTIAL_KEY).run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void shouldRefuseToStartInEveryProfileWithoutTheSystemKey() {
        runner(null, CREDENTIAL_KEY).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageStartingWith("No system encryption key.");
        });
    }

    @Test
    void shouldRefuseToStartInEveryProfileWithoutTheCredentialKey() {
        runner(SYSTEM_KEY, null).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageStartingWith("No credential encryption key.");
        });
    }
}
