package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.InitiateRequest;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.OfflineNetwork;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class OutlineConnectionStrategyTest extends BaseUnitTest {

    @BeforeAll
    static void declarePublicHosts() {
        OfflineNetwork.answer("app.getoutline.com", OfflineNetwork.PUBLIC_ADDRESS);
    }

    private OutlineConnectionStrategy strategy() {
        return new OutlineConnectionStrategy(new OutlineOriginPolicy(Set.of("https://app.getoutline.com")));
    }

    private InitiateRequest request(String serverUrl) {
        return new InitiateRequest(1L, IntegrationKind.OUTLINE, serverUrl, "tok-123", 42L);
    }

    @Test
    void shouldAskToCheckTheKeyForAnyTeamOfTheServer() {
        assertThat(strategy().initiate(request("https://app.getoutline.com")).question())
                .isEqualTo(new Question("https://app.getoutline.com", "tok-123", null, List.of()));
    }

    @Test
    void initiate_rejectsAnOriginOutsideTheOperatorAllowlist() {
        assertThatThrownBy(() -> strategy().initiate(request("https://outline.example.com")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("is not approved");
    }
}
