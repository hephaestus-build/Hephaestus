package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhooks.ingress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.WebhookRegistrations;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Team;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier.VerificationResult;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier.WebhookRequest;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class SlackEventsApiSignatureVerifierTest extends BaseUnitTest {

    private static final String SECRET = "test-signing-secret";

    private static final UUID APP = UUID.randomUUID();
    private static final String PATH = "/" + APP;
    private final SlackEventsApiSignatureVerifier verifier = new SlackEventsApiSignatureVerifier(
            id -> id.equals(APP)
                    ? Optional.of(new WebhookRegistrations.Registration(id, "A1", SECRET))
                    : Optional.empty(),
            JsonMapper.builder().build(),
            new SlackSubjectKeyDeriver());

    @Test
    void urlVerificationRespondsWithPlainChallenge() {
        byte[] body = "{\"type\":\"url_verification\",\"challenge\":\"abc123\"}".getBytes(StandardCharsets.UTF_8);

        VerificationResult result = verifier.verify(new WebhookRequest(
                PATH, null, body, signedHeaders(body, Instant.now().getEpochSecond())));

        assertThat(result).isInstanceOf(VerificationResult.RespondImmediately.class);
        VerificationResult.RespondImmediately response = (VerificationResult.RespondImmediately) result;
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.contentType()).isEqualTo("text/plain; charset=utf-8");
        assertThat(new String(response.body(), StandardCharsets.UTF_8)).isEqualTo("abc123");
    }

    @ParameterizedTest
    @ValueSource(strings = {"reaction_added", "reaction_removed", "file_shared", "file_deleted", "file_change"})
    void shouldDiscardActorsAndFileContentsBeforeRouting(String type) {
        byte[] body = """
            {"api_app_id":"A1","team_id":"T1","event_id":"Ev1","event":{"type":"%s","user":"UACTOR","item_user":"UAUTHOR",
            "reaction":"heart","item":{"type":"message","channel":"C1","ts":"1790000000.000001"},
            "file":{"id":"F1","url_private":"secret","preview":"hidden"}}}
            """.formatted(type).getBytes(StandardCharsets.UTF_8);
        var verified = (VerificationResult.Verified) verifier.verify(new WebhookRequest(
                PATH, null, body, signedHeaders(body, Instant.now().getEpochSecond())));
        var kept = JsonMapper.builder()
                .build()
                .readTree(Objects.requireNonNull(verified.content()).get());
        assertThat(kept.toString()).doesNotContain("UACTOR", "UAUTHOR", "heart", "secret", "hidden");
        assertThat(verified.event().apply(kept).subject()).isEqualTo("slack.T1.workspace." + type);
        assertThat(verified.deliveryKey().get()).isEqualTo(APP + ":slack-Ev1");
        if (type.startsWith("file_"))
            assertThat(kept.at("/event/file_id").asString()).isEqualTo("F1");
        else assertThat(kept.at("/event/item/ts").asString()).isEqualTo("1790000000.000001");
    }

    @ParameterizedTest
    @ValueSource(strings = {"im", "channel"})
    void shouldDiscardFileBodiesReactorsAndQuotedTextBeforeRoutingMessages(String channelType) {
        byte[] body = """
            {"api_app_id":"A1","team_id":"T1","event_id":"Ev1","event":{"type":"message","channel_type":"%s",
            "channel":"C1","user":"U1","ts":"1790000000.000001","text":"question",
            "reactions":[{"users":["UACTOR"]}],"files":[{"url_private":"secret","preview":"hidden"}],
            "previous_message":{"text":"quoted"},"blocks":[{"text":"duplicate"}]}}
            """.formatted(channelType).getBytes(StandardCharsets.UTF_8);
        var verified = (VerificationResult.Verified) verifier.verify(new WebhookRequest(
                PATH, null, body, signedHeaders(body, Instant.now().getEpochSecond())));
        var kept = JsonMapper.shared()
                .readTree(Objects.requireNonNull(verified.content()).get());
        assertThat(kept.toString()).doesNotContain("UACTOR", "secret", "hidden", "quoted", "duplicate");
        assertThat(kept.at("/event/text").asString()).isEqualTo("question");
        assertThat(kept.at("/event/has_files").asBoolean(false)).isEqualTo("im".equals(channelType));
        assertThat(verified.event().apply(kept).subject())
                .isEqualTo("im".equals(channelType) ? "slack.T1.U1.message_im" : "slack.T1.C1.message");
        assertThat(verified.deliveryKey().get()).isEqualTo(APP + ":slack-Ev1");
    }

    @Test
    void shouldPreserveTheAnswerMarkerWithoutTheDeletedAnswerOrItsAttachments() {
        var kept = routed("""
            {"event_id":"Ev2","authorizations":[{"team_id":"T1"}],"type":"event_callback",
            "event":{"type":"message","channel_type":"im","channel":"D1","subtype":"message_deleted",
            "deleted_ts":"1790000000.000100","event_ts":"1790000001.000100",
            "previous_message":{"ts":"1790000000.000100","text":"old","user":"UBOT","bot_id":"B1",
            "files":[{"url_private":"secret"}],"metadata":{"event_type":"hephaestus_delivery",
            "event_payload":{"kind":"answer","v":1,"key":"identifier","other":"unrelated"}}}}}
            """);
        assertThat(kept.toString()).doesNotContain("old", "secret", "unrelated");
        assertThat(kept.path("team_id").asString()).isEqualTo("T1");
        assertThat(kept.at("/event/previous_message/metadata/event_payload/key").asString())
                .isEqualTo("identifier");
        assertThat(kept.at("/event/previous_message/user").asString()).isEqualTo("UBOT");
        assertThat(kept.at("/event/deleted_ts").asString()).isEqualTo("1790000000.000100");
    }

    @Test
    void shouldRouteTheNewEditWithoutItsEarlierTextOrReactors() {
        var kept = routed("""
            {"event_id":"Ev3","team_id":"T1","event":{"type":"message","subtype":"message_changed",
             "channel":"C1","channel_type":"channel","previous_message":{"text":"before"},
             "message":{"user":"U1","ts":"1790000000.000100","thread_ts":"1790000000.000001","text":"after",
             "edited":{"ts":"1790000001.000100","user":"UACTOR"},"reactions":[{"users":["UACTOR"]}]}}}
            """);
        assertThat(kept.toString()).doesNotContain("before", "UACTOR");
        assertThat(kept.at("/event/message/thread_ts").asString()).isEqualTo("1790000000.000001");
        assertThat(kept.at("/event/message/edited/ts").asString()).isEqualTo("1790000001.000100");
        assertThat(kept.at("/event/message/text").asString()).isEqualTo("after");
    }

    /** Slack sends the deletion of a message with replies as a change of the message. */
    @ParameterizedTest
    @ValueSource(strings = {"channel", "im"})
    void shouldRouteTheChangeToADeletedMessageWithRepliesAsItsDeletion(String channelType) {
        var kept = routed("""
            {"event_id":"Ev4","team_id":"T1","event":{"type":"message","subtype":"message_changed","hidden":true,
             "channel":"C1","channel_type":"%s","event_ts":"1790000002.000100",
             "previous_message":{"user":"U1","text":"before","ts":"1790000000.000100","thread_ts":"1790000000.000100"},
             "message":{"subtype":"tombstone","user":"USLACKBOT","text":"This message was deleted.",
             "ts":"1790000000.000100","thread_ts":"1790000000.000100"}}}
            """.formatted(channelType));

        var event = new SlackSubjectKeyDeriver().read(APP, kept);
        assertThat(event.onlyRemoves()).isTrue();
        assertThat(event.whilePaused()).isTrue();
        assertThat(kept.get("event")).isEqualTo(JsonMapper.shared().readTree("""
            {"type":"message","subtype":"message_deleted","channel":"C1","channel_type":"%s",
             "event_ts":"1790000002.000100","deleted_ts":"1790000000.000100",
             "previous_message":{"user":"U1","ts":"1790000000.000100","thread_ts":"1790000000.000100"}}
            """.formatted(channelType)));
    }

    private JsonNode routed(String json) {
        byte[] body = ("{\"api_app_id\":\"A1\"," + json.stripLeading().substring(1)).getBytes(StandardCharsets.UTF_8);
        var verified = (VerificationResult.Verified) verifier.verify(new WebhookRequest(
                PATH, null, body, signedHeaders(body, Instant.now().getEpochSecond())));
        return JsonMapper.shared()
                .readTree(Objects.requireNonNull(verified.content()).get());
    }

    @Test
    void validEventCallbackIsVerified() {
        byte[] body =
                "{\"api_app_id\":\"A1\",\"type\":\"event_callback\",\"event_id\":\"Ev1\",\"event\":{\"type\":\"message\"}}"
                        .getBytes(StandardCharsets.UTF_8);

        VerificationResult result = verifier.verify(new WebhookRequest(
                PATH, null, body, signedHeaders(body, Instant.now().getEpochSecond())));

        assertThat(result).isInstanceOf(VerificationResult.Verified.class);
    }

    @Test
    void aSignedBodyThatIsNoJsonIsNotARefusedSignature() {
        byte[] body = "{not json".getBytes(StandardCharsets.UTF_8);

        VerificationResult result = verifier.verify(new WebhookRequest(
                PATH, null, body, signedHeaders(body, Instant.now().getEpochSecond())));

        assertThat(result).isInstanceOf(VerificationResult.Verified.class);
    }

    /** HTTP header names have no case, and a proxy can send them in lower case. */
    @Test
    void shouldReadTheSignatureHeadersInAnyCase() {
        byte[] body = "{\"api_app_id\":\"A1\",\"type\":\"event_callback\"}".getBytes(StandardCharsets.UTF_8);
        long now = Instant.now().getEpochSecond();

        VerificationResult result = verifier.verify(new WebhookRequest(
                PATH,
                null,
                body,
                Map.of("x-slack-request-timestamp", String.valueOf(now), "x-slack-signature", signature(body, now))));

        assertThat(result).isInstanceOf(VerificationResult.Verified.class);
    }

    @Test
    void shouldReportAMissingSignatureWhenTheHeadersAreAbsent() {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);

        assertThat(verifier.verify(new WebhookRequest(PATH, null, body, Map.of("Content-Type", "application/json"))))
                .isInstanceOf(VerificationResult.MissingSignature.class);
    }

    @Test
    void invalidSignatureIsRejected() {
        byte[] body =
                "{\"api_app_id\":\"A1\",\"type\":\"event_callback\",\"event_id\":\"Ev1\",\"event\":{\"type\":\"message\"}}"
                        .getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = Map.of(
                "X-Slack-Request-Timestamp",
                String.valueOf(Instant.now().getEpochSecond()),
                "X-Slack-Signature",
                "v0=deadbeef");

        VerificationResult result = verifier.verify(new WebhookRequest(PATH, null, body, headers));

        assertThat(result).isInstanceOf(VerificationResult.Invalid.class);
    }

    @Test
    void expiredTimestampIsRejected() {
        byte[] body =
                "{\"api_app_id\":\"A1\",\"type\":\"event_callback\",\"event_id\":\"Ev1\",\"event\":{\"type\":\"message\"}}"
                        .getBytes(StandardCharsets.UTF_8);
        long expiredTimestamp = Instant.now().getEpochSecond() - 301;

        VerificationResult result =
                verifier.verify(new WebhookRequest(PATH, null, body, signedHeaders(body, expiredTimestamp)));

        assertThat(result).isInstanceOf(VerificationResult.StaleTimestamp.class);
    }

    @Test
    void shouldReadAClickFromItsFormAndNameNoPerson() {
        String json =
                "{\"api_app_id\":\"A1\",\"type\":\"block_actions\",\"team\":{\"id\":\"T1\"},\"user\":{\"id\":\"U1\"},\"text\":\"ä & =\"}";

        var click = click("token=x&payload=" + URLEncoder.encode(json, StandardCharsets.UTF_8));

        assertThat(click.bareAnswer()).isTrue();
        assertThat(Objects.requireNonNull(click.content()).get())
                .asString(StandardCharsets.UTF_8)
                .isEqualTo(json);
        assertThat(click.event().apply(JsonMapper.shared().readTree(json)))
                .isEqualTo(new VerifiedEvent(
                        "slack.T1.workspace.block_actions",
                        new Team("https://slack.com", "T1", APP),
                        false,
                        true,
                        List.of()));
    }

    /** Slack signs a repeated request again, so only the content tells that it is the same click. */
    @Test
    void shouldKnowARepeatedClickByItsContent() {
        String first = "payload=" + URLEncoder.encode("{\"trigger_id\":\"1\"}", StandardCharsets.UTF_8);
        String second = "payload=" + URLEncoder.encode("{\"trigger_id\":\"2\"}", StandardCharsets.UTF_8);

        assertThat(click(first).deliveryKey().get())
                .isEqualTo(click(first + "&signed=again").deliveryKey().get())
                .isNotEqualTo(click(second).deliveryKey().get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "other=1", "payload=", "payload=%zz", "payload=%7B%7D"})
    void shouldRefuseASignedClickWithoutAnEvent(String form) {
        var click = click(form);
        var payload = JsonMapper.shared()
                .readTree(Objects.requireNonNull(click.content()).get());

        assertThatThrownBy(() -> click.event().apply(payload)).isInstanceOf(IllegalArgumentException.class);
    }

    private VerificationResult.Verified click(String form) {
        byte[] body = form.getBytes(StandardCharsets.UTF_8);
        return (VerificationResult.Verified) verifier.verify(new WebhookRequest(
                PATH + "/interactivity",
                null,
                body,
                signedHeaders(body, Instant.now().getEpochSecond())));
    }

    @Test
    void shouldRefuseASignedDeliveryBelowItsOwnAddress() {
        byte[] body = "{\"type\":\"url_verification\",\"challenge\":\"abc123\"}".getBytes(StandardCharsets.UTF_8);

        assertThat(verifier.verify(new WebhookRequest(
                        "/other", null, body, signedHeaders(body, Instant.now().getEpochSecond()))))
                .isEqualTo(new VerificationResult.Invalid("unknown-address"));
    }

    @Test
    void refusesAnotherRegistrationOrNativeAppEvenWithAValidSignature() {
        var body = "{\"api_app_id\":\"A2\",\"type\":\"event_callback\"}".getBytes(StandardCharsets.UTF_8);
        var headers = signedHeaders(body, Instant.now().getEpochSecond());
        for (String path : List.of(PATH, "/" + UUID.randomUUID(), "", PATH + "/extra")) {
            assertThat(verifier.verify(new WebhookRequest(path, null, body, headers)))
                    .isInstanceOf(VerificationResult.Invalid.class);
        }
    }

    private static Map<String, String> signedHeaders(byte[] body, long timestamp) {
        return Map.of(
                "X-Slack-Request-Timestamp",
                String.valueOf(timestamp),
                "X-Slack-Signature",
                signature(body, timestamp));
    }

    private static String signature(byte[] body, long timestamp) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update(("v0:" + timestamp + ":").getBytes(StandardCharsets.UTF_8));
            return "v0=" + HexFormat.of().formatHex(mac.doFinal(body));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
