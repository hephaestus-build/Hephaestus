package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Absent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Entries;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Failed;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Mode;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Part;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Person;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Text;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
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
        doThrow(new ConnectionEndedException(GRANT.workspaceId()))
                .when(keys)
                .requireCurrent(GRANT, ConnectionPurpose.WORK);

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

    @Test
    void shouldKeepTextOutOfLogs() {
        assertThat(new Text("private content")).hasToString("Text[redacted]");
    }

    @ParameterizedTest
    @EnumSource(Person.class)
    void shouldReturnALimitToThePersonWithoutASecondRequest(Person person) {
        var calls = new AtomicInteger();
        var reader = refusing(HttpStatus.TOO_MANY_REQUESTS, "2", calls);
        assertThatThrownBy(() -> reader.catalog(GRANT, person)).isInstanceOf(ThrottleException.class);
        assertThat(calls).hasValue(1);
    }

    @ParameterizedTest
    @EnumSource(Person.class)
    void shouldMakeOneAttemptForAPersonDuringAnOutage(Person person) {
        var calls = new AtomicInteger();
        assertThat(refusing(HttpStatus.SERVICE_UNAVAILABLE, "2", calls).catalog(GRANT, person))
                .isInstanceOf(Failed.class);
        assertThat(calls).hasValue(1);
    }

    @ParameterizedTest
    @CsvSource({"503,true", "401,false"})
    void shouldClassifyTheFailureWithoutPassingOnTheStatus(int status, boolean temporary) {
        var reader = refusing(HttpStatus.valueOf(status), null, new AtomicInteger());
        var failed = (Failed) reader.catalog(GRANT, Mode.DELIVERY);
        assertThat(failed.temporary()).isEqualTo(temporary);
        assertThat(failed.reason()).isEqualTo("Outline answered with an error");
    }

    @ParameterizedTest
    @CsvSource({"503,true", "401,false", "403,false", "404,false"})
    void shouldSayThatOutlineDidNotAnswerOnlyForAnOutage(int status, boolean outage) {
        var reader = refusing(HttpStatus.valueOf(status), null, new AtomicInteger());

        assertThat(reader.compare(GRANT, "doc", UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(outage ? Failed.class : Absent.class);
    }

    @Test
    void shouldReturnALimitInsteadOfARefusalWhenOutlineAsksToWaitWithA403() {
        var calls = new AtomicInteger();
        var reader = refusing(HttpStatus.FORBIDDEN, "2", calls);

        assertThatThrownBy(() -> reader.compare(GRANT, "doc", UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(ThrottleException.class);
        assertThat(calls).hasValue(1);
    }

    private GrantedOutlineContent refusing(HttpStatus status, @Nullable String retryAfter, AtomicInteger calls) {
        when(keys.keyOf(GRANT)).thenReturn(Optional.of(new BearerToken("stored", null)));
        return new GrantedOutlineContent(
                keys,
                OutlineClientFixture.client(
                        request -> {
                            calls.incrementAndGet();
                            var answer = ClientResponse.create(status);
                            if (retryAfter != null) answer.header(HttpHeaders.RETRY_AFTER, retryAfter);
                            return Mono.just(answer.build());
                        },
                        SERVER));
    }

    @ParameterizedTest
    @CsvSource({"'',''", "'null',''", "admin,''", "read,read", "read_write,read_write"})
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
