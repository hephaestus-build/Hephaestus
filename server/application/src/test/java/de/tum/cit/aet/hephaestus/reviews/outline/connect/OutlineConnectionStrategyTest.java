package de.tum.cit.aet.hephaestus.reviews.outline.connect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineApiClient;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineApiClient.OutlineIdentity;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.InitiateRequest;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.OfflineNetwork;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class OutlineConnectionStrategyTest extends BaseUnitTest {

    @BeforeAll
    static void declarePublicHosts() {
        OfflineNetwork.answer("app.getoutline.com", OfflineNetwork.PUBLIC_ADDRESS);
    }

    @Mock
    private OutlineApiClient outlineApiClient;

    private OutlineConnectionStrategy strategy() {
        return new OutlineConnectionStrategy(
                outlineApiClient, new OutlineOriginPolicy(Set.of("https://app.getoutline.com")));
    }

    private InitiateRequest request(String serverUrl) {
        return new InitiateRequest(1L, IntegrationKind.OUTLINE, serverUrl, "tok-123", 42L);
    }

    @Test
    void initiate_validatesTokenAndAcceptsInlineWithTheTeamAsInstanceKey() {
        when(outlineApiClient.validateToken("https://app.getoutline.com", "tok-123"))
                .thenReturn(new OutlineIdentity("team-9", "Acme", "user-1"));
        OutlineConnectionStrategy strategy = strategy();

        var inline = strategy.initiate(request("https://app.getoutline.com"));

        assertThat(inline.config()).isEqualTo(new OutlineConfig("https://app.getoutline.com"));
        assertThat(inline.instanceKey()).isEqualTo("team-9");
        assertThat(inline.credentials()).isInstanceOf(BearerToken.class);
        assertThat(((BearerToken) inline.credentials()).token()).isEqualTo("tok-123");
    }

    @Test
    void initiate_rejectsAnOriginOutsideTheOperatorAllowlist() {
        assertThatThrownBy(() -> strategy().initiate(request("https://outline.example.com")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("is not approved");

        verifyNoInteractions(outlineApiClient);
    }
}
