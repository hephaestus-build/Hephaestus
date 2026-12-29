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
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Entries;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Mode;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Part;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

/** Another module names the grant. Which key goes to Outline is decided here. */
class GrantedOutlineContentTest extends BaseUnitTest {
    private static final String SERVER = "https://wiki.example.com";
    private static final Access GRANT = OutlineClientFixture.access(
            42L, "team", SERVER, new ConnectionFencingToken(71L, IntegrationKind.OUTLINE, 2L, 3L));

    private final OutlineKeys keys = mock(OutlineKeys.class);
    private final List<String> sent = new ArrayList<>();
    private final GrantedOutlineContent content = new GrantedOutlineContent(
            keys,
            OutlineClientFixture.client(
                    request -> {
                        sent.add(request.headers().getFirst(HttpHeaders.AUTHORIZATION));
                        return Mono.just(ClientResponse.create(HttpStatus.OK)
                                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                                .body("{\"data\":[]}")
                                .build());
                    },
                    SERVER));

    @Test
    void shouldSendTheKeyOfTheGrantAndReportTheAnswer() {
        when(keys.keyOf(GRANT)).thenReturn(Optional.of(new BearerToken("stored", null)));

        content.text(GRANT, Part.DOCUMENTS, "col-1", Mode.DELIVERY);

        assertThat(sent).containsExactly("Bearer stored");
        verify(keys).observeKey(eq(GRANT), any(), eq(false));
    }

    @Test
    void shouldSendNothingForAGrantThatIsNoLongerCurrent() {
        doThrow(new ConnectionEndedException(GRANT.workspaceId())).when(keys).requireCurrent(GRANT);

        assertThatThrownBy(() -> content.text(GRANT, Part.MARKDOWN, "doc-1", Mode.DELIVERY))
                .isInstanceOf(ConnectionEndedException.class);

        assertThat(sent).isEmpty();
    }

    @Test
    void shouldSendNothingWithoutAReadableKey() {
        when(keys.keyOf(GRANT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> content.catalog(GRANT, Mode.DELIVERY)).isInstanceOf(EntityNotFoundException.class);

        assertThat(sent).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"'',''", "'null',''", "read,read", "read_write,read_write"})
    void shouldPreserveThePermissionOfTheCollectionWithoutGuessing(String permission, String expected) {
        String field = permission.isEmpty()
                ? ""
                : ",\"permission\":" + (permission.equals("null") ? "null" : "\"" + permission + "\"");
        String body = """
                {"data":[{"id":"one","archivedAt":"2026-03-01T00:00:00Z","deletedAt":"2026-03-02T00:00:00Z"%s}]}
                """.formatted(field);
        when(keys.keyOf(GRANT)).thenReturn(Optional.of(new BearerToken("stored", null)));
        var reader = new GrantedOutlineContent(
                keys,
                OutlineClientFixture.client(
                        request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                                .body(body)
                                .build()),
                        SERVER));

        var entry = ((Entries) reader.catalog(GRANT, Mode.DELIVERY)).entries().getFirst();
        assertThat(entry.id()).isEqualTo("one");
        assertThat(entry.permission()).isEqualTo(expected.isEmpty() ? null : expected);
        assertThat(entry.origin()).isEqualTo(SERVER);
        assertThat(entry.archivedAt()).isEqualTo(Instant.parse("2026-03-01T00:00:00Z"));
        assertThat(entry.deletedAt()).isEqualTo(Instant.parse("2026-03-02T00:00:00Z"));
    }
}
