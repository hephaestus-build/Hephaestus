package de.tum.cit.aet.hephaestus.accounts.identities.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class IntegrationKindTest extends BaseUnitTest {
    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                " ",
                " github",
                "github",
                "GITHUB ",
                "A.B",
                "A/B",
                "2X",
                "ABCDEFGHIJKLMNOPQRSTUVWXYZABCDEFGHIJKLMNOPQRSTUVW"
            })
    void shouldRefuseMalformedStoredKeys(String key) {
        assertThatThrownBy(() -> IntegrationKind.fromName(key)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseASecondMeaningForAnAccountKey() {
        assertThatThrownBy(() -> new IntegrationKind("GITHUB", IntegrationFamily.DOCUMENTATION, "Docs"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** A new provider type needs an integration of the same name, or joins OIDC in this exclusion. */
    @ParameterizedTest
    @EnumSource(value = IdentityProviderType.class, names = "OIDC", mode = EnumSource.Mode.EXCLUDE)
    void shouldNameTheIntegrationOfEveryProviderThatHasOne(IdentityProviderType type) {
        assertThat(IntegrationKind.of(type)).isEqualTo(IntegrationKind.fromName(type.name()));
    }

    @Test
    void shouldNameNoIntegrationForASignInIssuer() {
        assertThat(IntegrationKind.of(IdentityProviderType.OIDC)).isNull();
    }

    /** If two integrations named one provider type, its identities would never resolve to the second one. */
    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind#linked")
    void shouldBeTheIntegrationOfAProviderType(IntegrationKind kind) {
        assertThat(IdentityProviderType.values()).anyMatch(type -> kind.equals(IntegrationKind.of(type)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldNameTheProviderOfASourceControlIntegration(IntegrationKind kind) {
        assertThat(kind.scmProviderType()).isEqualTo(IdentityProviderType.valueOf(kind.name()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SLACK", "OUTLINE", "FIGMA"})
    void shouldRefuseEveryOtherIntegrationAsSourceControl(IntegrationKind kind) {
        assertThatThrownBy(kind::scmProviderType).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldKeepANameToShowForAToolThatIsNoAccountProvider() {
        assertThat(IntegrationKind.fromName("QUILLROOM").displayName()).isEqualTo("Quillroom");
        assertThat(IntegrationKind.fromName("SLACK").displayName()).isEqualTo("Slack");
    }
}
