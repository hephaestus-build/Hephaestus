package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

class OutlineApiClientSsrfTest extends BaseUnitTest {

    private final OutlineApiClient client =
            OutlineClientFixture.client(request -> Mono.error(new AssertionError("sent")));

    @Test
    void validateToken_rejectsBlankServerUrl() {
        assertThatThrownBy(() -> client.validateToken("  ", "tok")).isInstanceOf(OutlineApiException.class);
    }

    @Test
    void validateToken_rejectsPublicButUnapprovedOrigin() {
        assertThatThrownBy(() -> client.validateToken("https://wiki.example.com", "tok"))
                .isInstanceOf(OutlineApiException.class);
    }
}
