package de.tum.cit.aet.hephaestus.connections.provider.outline.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineContentClient;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

/** Another module names the grant. Which key goes to Outline is decided here. */
class GrantedOutlineContentTest extends BaseUnitTest {
    private static final String SERVER = "https://wiki.example.com";
    private static final Grant GRANT =
            new Grant(42L, "team", SERVER, new ConnectionFencingToken(71L, IntegrationKind.OUTLINE, 2L, 3L));

    private final OutlineAccess access = mock(OutlineAccess.class);
    private final OutlineKeys keys = mock(OutlineKeys.class);
    private final List<String> sent = new ArrayList<>();
    private final OutlineContentClient content = new GrantedOutlineContent(
            access,
            keys,
            OutlineClientFixture.client(
                    request -> {
                        sent.add(request.headers().getFirst(HttpHeaders.AUTHORIZATION));
                        return Mono.just(ClientResponse.create(HttpStatus.OK)
                                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                                .body("{\"data\":[]}")
                                .build());
                    },
                    SERVER),
            OutlineClientFixture.limits(Clock.systemUTC()));

    @Test
    void shouldSendTheKeyOfTheGrantAndReportTheAnswer() {
        when(keys.keyOf(GRANT)).thenReturn(Optional.of(new BearerToken("stored", null)));

        content.listDocuments(GRANT, "col-1", Supplier::get);

        assertThat(sent).containsExactly("Bearer stored");
        verify(access).observeKey(eq(GRANT), any(), eq(false));
    }

    @Test
    void shouldSendNothingForAGrantThatIsNoLongerCurrent() {
        doThrow(new ConnectionEndedException(GRANT.workspaceId())).when(access).requireCurrent(GRANT);

        assertThatThrownBy(() -> content.exportDocument(GRANT, "doc-1")).isInstanceOf(ConnectionEndedException.class);

        assertThat(sent).isEmpty();
    }

    @Test
    void shouldSendNothingWithoutAReadableKey() {
        when(keys.keyOf(GRANT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> content.listCollections(GRANT, Supplier::get))
                .isInstanceOf(EntityNotFoundException.class);

        assertThat(sent).isEmpty();
    }
}
