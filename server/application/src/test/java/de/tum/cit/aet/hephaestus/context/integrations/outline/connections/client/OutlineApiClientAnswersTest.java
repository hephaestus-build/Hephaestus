package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient.OutlineIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Deletion;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineWebhookClient.Subscription;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

/**
 * Which answers of Outline the client takes as a fact. A removal ends when the client says that a subscription is absent
 * or deleted, so an incomplete answer must not say that.
 */
class OutlineApiClientAnswersTest extends BaseUnitTest {

    private static final String SERVER_URL = "https://wiki.example.com";
    private static final String KEY = "ol_api_secret";

    private final AtomicInteger calls = new AtomicInteger();

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "200 | {\"success\":true}  | true",
                "200 | {\"success\":false} | false",
                "200 | {}                  | false",
                "202 | {\"success\":true}  | false"
            })
    void shouldReportADeletedSubscriptionOnlyWhenOutlineConfirmsIt(int status, String body, boolean deleted) {
        assertThat(answering(status, body).deleteWebhookSubscription(SERVER_URL, KEY, "sub-1"))
                .isEqualTo(deleted);
    }

    @Test
    void shouldFailWhenOutlineReturnsNoSubscriptionListing() {
        var client = answering(200, "{}");

        assertThatThrownBy(() -> client.listWebhookSubscriptions(SERVER_URL, KEY))
                .isInstanceOf(OutlineApiException.class);
    }

    @Test
    void shouldRenewWhenTheSubscriptionOmitsARequiredEvent() {
        var events = String.join("\",\"", OutlineWebhookEvents.SUBSCRIBED_EVENTS);
        var client = answering(200, """
                {"data":[{"enabled":true,"events":["documents.update"]},
                         {"enabled":false,"events":["%s"]},
                         {"enabled":true,"events":["%s"]}]}
                """.formatted(events, events));
        assertThat(client.listWebhookSubscriptions(SERVER_URL, KEY))
                .extracting(Subscription::deliversAllEvents)
                .containsExactly(false, false, true);
    }

    @Test
    void shouldFindASubscriptionOnALaterPage() {
        String full = IntStream.range(0, 100)
                .mapToObj(i -> "{\"id\":\"other-" + i + "\"}")
                .collect(Collectors.joining(",", "{\"data\":[", "]}"));
        var client = answering(200, full, "{\"data\":[{\"id\":\"sub-1\"}]}");

        assertThat(client.listWebhookSubscriptions(SERVER_URL, KEY))
                .hasSize(101)
                .extracting(Subscription::id)
                .contains("sub-1");
    }

    @Test
    void shouldReturnTheIdOfTheSubscriptionThatOutlineCreated() {
        assertThat(create(answering(200, "{\"data\":{\"id\":\"sub-1\"}}"))).isEqualTo("sub-1");
        assertThat(create(answering(200, "{}"))).isNull();
    }

    /** Outline can have created the subscription before it failed, and a second request would create another one. */
    @Test
    void shouldAskOnlyOnceForASubscriptionWhenOutlineFails() {
        var client = answering(503, "{}");

        assertThatThrownBy(() -> create(client)).isInstanceOf(OutlineApiException.class);

        assertThat(calls).hasValue(1);
    }

    @Test
    void shouldFailWhenTheAnswerHasNoDocument() {
        assertThatThrownBy(() -> answering(200, "{}").findReadableDocument(SERVER_URL, KEY, "doc-1"))
                .isInstanceOf(OutlineApiException.class);
    }

    @Test
    void shouldReportAMissingDocumentOnlyWhenOutlineDoesNotHaveIt() {
        assertThat(answering(404, "{\"error\":\"not_found\"}").getDocumentInfo(SERVER_URL, KEY, "doc-1"))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void shouldFailWhenOutlineRefusesToShowADocument(int status) {
        var client = answering(status, "{}");

        assertThatThrownBy(() -> client.getDocumentInfo(SERVER_URL, KEY, "doc-1"))
                .isInstanceOf(OutlineApiException.class);
    }

    @ParameterizedTest
    @CsvSource({"403, authorization_error", "403, permission_required", "404, not_found"})
    void shouldFindNoReadableDocumentWhenOutlineHidesItOrDoesNotHaveIt(int status, String error) {
        assertThat(answering(status, "{\"error\":\"" + error + "\"}").findReadableDocument(SERVER_URL, KEY, "doc-1"))
                .isEmpty();
    }

    /** These say something about the key or the server, and nothing about the document or the collection. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "401 | {\"error\":\"authentication_required\"}",
                "403 | {\"error\":\"user_suspended\"}",
                "403 | {\"error\":\"authorization_error\",\"message\":\"API key does not have access to this resource\"}",
                "403 | {\"error\":\"authorization_error\",\"message\":\"Access token does not have access to this resource\"}",
                "503 | {}"
            })
    void shouldNotTakeARefusedKeyOrAFailureForAnAbsence(int status, String body) {
        var client = answering(status, body);

        assertThatThrownBy(() -> client.findReadableDocument(SERVER_URL, KEY, "doc-1"))
                .isInstanceOf(OutlineApiException.class);
        assertThatThrownBy(() -> client.collectionDeleted(SERVER_URL, KEY, "col-1"))
                .isInstanceOf(OutlineApiException.class);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "200 | {\"data\":{\"id\":\"col-1\"}}           | NO",
                "403 | {\"error\":\"authorization_error\"}   | UNKNOWN",
                "404 | {\"ok\":false,\"error\":\"not_found\"} | YES"
            })
    void shouldReportADeletedCollectionOnlyWhenOutlineSaysSo(int status, String body, Deletion deleted) {
        assertThat(answering(status, body).collectionDeleted(SERVER_URL, KEY, "col-1"))
                .isEqualTo(deleted);
    }

    @ParameterizedTest
    @CsvSource({"403, <html>Forbidden</html>", "404, <html>Not Found</html>"})
    void shouldFailWhenAProxyAnswersInPlaceOfOutline(int status, String body) {
        var client = answering(status, body);

        assertThatThrownBy(() -> client.getDocumentInfo(SERVER_URL, KEY, "doc-1"))
                .isInstanceOf(OutlineApiException.class);
        assertThatThrownBy(() -> client.findReadableDocument(SERVER_URL, KEY, "doc-1"))
                .isInstanceOf(OutlineApiException.class);
        assertThatThrownBy(() -> client.collectionDeleted(SERVER_URL, KEY, "col-1"))
                .isInstanceOf(OutlineApiException.class);
    }

    @Test
    void shouldReadTheTeamAndTheUserOfAKey() {
        var client = answering(
                200,
                "{\"data\":{\"team\":{\"id\":\"team-1\",\"name\":\"Acme\"},\"user\":{\"id\":\"u-1\",\"isSuspended\":false}}}");

        assertThat(client.validateToken(SERVER_URL + "/", KEY)).isEqualTo(new OutlineIdentity("team-1", "Acme", "u-1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "null"})
    void cannotAttributeCommentsToAnUnconfirmedKeyOwner(String suspended) {
        var client = answering(200, """
            {"data":{"team":{"id":"team-1"},"user":{"id":"owner","isSuspended":%s}}}
            """.formatted(suspended));
        assertThat(client.validateToken(SERVER_URL, KEY).userId()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"data\":{}}", "{\"data\":{\"team\":{\"name\":\"Acme\"}}}"})
    void shouldNotAcceptAKeyWhenOutlineNamesNoTeam(String body) {
        var client = answering(200, body);

        assertThatThrownBy(() -> client.validateToken(SERVER_URL, KEY)).isInstanceOf(OutlineApiException.class);
    }

    private static @Nullable String create(OutlineApiClient client) {
        return client.createWebhookSubscription(
                SERVER_URL, KEY, "Hephaestus", "https://heph.example.com/hook", "secret", List.of("documents.update"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"member", "admin", "viewer", "guest", "unknown", ""})
    void requiresAnActiveNonGuestKeyOwnerForHistory(String role) {
        var access = OutlineClientFixture.access(
                42L, "team", SERVER_URL, new ConnectionFencingToken(71L, IntegrationKind.OUTLINE, 2L, 3L));
        var from = UUID.randomUUID();
        var to = UUID.randomUUID();
        var auth = "{\"data\":{\"team\":{\"id\":\"team\"},\"user\":{\"id\":\"reader\",\"isSuspended\":false"
                + (role.isEmpty() ? "" : ",\"role\":\"" + role + "\"") + "}}}";
        String revision = "{\"data\":{\"id\":\"%s\",\"documentId\":\"doc\",\"text\":\"%s\"}}";
        var first = revision.formatted(from, "start");
        var second = revision.formatted(to, "finish");
        var client = answering(200, auth, first, second);
        var pair = OutlineActivity.compare(client, access, KEY, "doc", from, to);
        if (List.of("member", "admin", "viewer").contains(role)) {
            assertThat(pair.orElseThrow().before()).isEqualTo("start");
            assertThat(pair.orElseThrow().after()).isEqualTo("finish");
            assertThat(calls.get()).isEqualTo(3);
        } else {
            assertThat(pair).isEmpty();
            assertThat(calls.get()).isOne();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"wrongDocument", "wrongRevision", "wrongTeam", "suspended"})
    void refusesMismatchedHistory(String issue) {
        var access = OutlineClientFixture.access(
                42L, "team", SERVER_URL, new ConnectionFencingToken(71L, IntegrationKind.OUTLINE, 2L, 3L));
        var from = UUID.randomUUID();
        var to = UUID.randomUUID();
        String revision = "{\"data\":{\"id\":\"%s\",\"documentId\":\"%s\",\"text\":\"version\"}}";
        var client = answering(
                200,
                "{\"data\":{\"team\":{\"id\":\"%s\"},\"user\":{\"id\":\"%s\",\"isSuspended\":%s,\"role\":\"member\"}}}"
                        .formatted(
                                issue.equals("wrongTeam") ? "elsewhere" : "team", "owner", issue.equals("suspended")),
                revision.formatted(from, "doc"),
                revision.formatted(
                        issue.equals("wrongRevision") ? from : to, issue.equals("wrongDocument") ? "other" : "doc"));
        assertThat(OutlineActivity.compare(client, access, KEY, "doc", from, to))
                .isEmpty();
    }

    /** Answers each call with the next body, and every later call with the last one. */
    private OutlineApiClient answering(int status, String... bodies) {
        return OutlineClientFixture.client(
                request -> Mono.just(ClientResponse.create(HttpStatus.valueOf(status))
                        .header("Content-Type", "application/json")
                        .body(bodies[Math.min(calls.getAndIncrement(), bodies.length - 1)])
                        .build()),
                SERVER_URL);
    }
}
