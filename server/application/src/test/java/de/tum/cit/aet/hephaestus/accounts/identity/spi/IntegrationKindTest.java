package de.tum.cit.aet.hephaestus.accounts.identity.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class IntegrationKindTest extends BaseUnitTest {
    /** A new provider type needs an integration of the same name, or joins OIDC in this exclusion. */
    @ParameterizedTest
    @EnumSource(value = IdentityProviderType.class, names = "OIDC", mode = EnumSource.Mode.EXCLUDE)
    void shouldNameTheIntegrationOfEveryProviderThatHasOne(IdentityProviderType type) {
        assertThat(IntegrationKind.of(type)).isEqualTo(IntegrationKind.valueOf(type.name()));
    }

    @Test
    void shouldNameNoIntegrationForASignInIssuer() {
        assertThat(IntegrationKind.of(IdentityProviderType.OIDC)).isNull();
    }

    /** If two integrations named one provider type, its identities would never resolve to the second one. */
    @ParameterizedTest
    @EnumSource(IntegrationKind.class)
    void shouldBeTheIntegrationOfAProviderType(IntegrationKind kind) {
        assertThat(IdentityProviderType.values()).anyMatch(type -> IntegrationKind.of(type) == kind);
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITHUB", "GITLAB"})
    void shouldNameTheProviderOfASourceControlIntegration(IntegrationKind kind) {
        assertThat(kind.scmProviderType()).isEqualTo(IdentityProviderType.valueOf(kind.name()));
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITHUB", "GITLAB"},
            mode = EnumSource.Mode.EXCLUDE)
    void shouldRefuseEveryOtherIntegrationAsSourceControl(IntegrationKind kind) {
        assertThatThrownBy(kind::scmProviderType).isInstanceOf(IllegalArgumentException.class);
    }
}
