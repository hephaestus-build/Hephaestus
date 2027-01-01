package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ResearchSubjectReference;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class PrivacyJournalManifestTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @ParameterizedTest
    @ValueSource(strings = {"SETTINGS_CHANGED", "DISAGREEMENT_RECORDED", "MUTED", "RECORD_CLOSED"})
    void shouldRefuseChangesThatRecoveryMayLose(String kind) {
        assertThatThrownBy(() -> PrivacyJournalKind.valueOf(kind)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldReadBackTheMessageReferencesThatTheJournalWrites() {
        Map<String, Object> refs = Map.of("recordId", UUID.randomUUID());

        assertThat(readBack(PrivacyJournalKind.RECORD_DELETED, refs)).isEqualTo(refs);
    }

    @Test
    void shouldReadBackAnImmutableReleaseAndItsLaterMappingErasure() {
        var releasedAt = Instant.parse("2026-11-24T12:00:00Z");
        var closedAt = releasedAt.plusSeconds(2);
        var dataset = UUID.randomUUID();
        Map<String, Object> release = Map.of(
                "datasetId",
                dataset,
                "workspaceId",
                5L,
                "receiptDigest",
                "a".repeat(64),
                "releasedAt",
                releasedAt,
                "useUntil",
                closedAt.plusSeconds(1),
                "subjectLinks",
                List.of(new ResearchSubjectReference(37L, "released-row", 17L)));
        Map<String, Object> closure = Map.of("datasetId", dataset, "closure", "DESTROYED", "closedAt", closedAt);

        assertThat(readBack(PrivacyJournalKind.RESEARCH_DATASET_RELEASED, release))
                .isEqualTo(release);
        var dated = new HashMap<>(release);
        dated.put("windowFrom", Instant.parse("2026-11-20T00:00:00Z"));
        assertThatThrownBy(() -> readBack(PrivacyJournalKind.RESEARCH_DATASET_RELEASED, dated))
                .isInstanceOf(IllegalArgumentException.class);
        dated.put("windowTo", Instant.parse("2026-11-24T00:00:00Z"));
        assertThat(readBack(PrivacyJournalKind.RESEARCH_DATASET_RELEASED, dated))
                .isEqualTo(dated);
        dated.put("windowTo", Instant.parse("2026-11-20T00:00:00Z"));
        assertThatThrownBy(() -> readBack(PrivacyJournalKind.RESEARCH_DATASET_RELEASED, dated))
                .isInstanceOf(IllegalArgumentException.class);
        dated.put("windowTo", releasedAt);
        assertThatThrownBy(() -> readBack(PrivacyJournalKind.RESEARCH_DATASET_RELEASED, dated))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(readBack(PrivacyJournalKind.RESEARCH_MAPPING_ERASED, closure))
                .isEqualTo(closure);
    }

    @Test
    void shouldDistinguishTheEndOfTodayAndTheUseDeadlineFromAFutureRelease() {
        var now = Instant.parse("2026-12-19T13:00:00Z");
        var midnight = Instant.parse("2026-12-20T00:00:00Z");
        var later = Instant.parse("2026-12-21T00:00:00Z");
        var kind = PrivacyJournalKind.RESEARCH_DATASET_RELEASED;
        assertThat(PrivacyJournalReferences.hasFutureEvent(
                        kind, Map.of("releasedAt", now, "windowTo", midnight, "useUntil", later), now))
                .isFalse();
        assertThat(PrivacyJournalReferences.hasFutureEvent(kind, Map.of("windowTo", later), now))
                .isTrue();
        assertThat(PrivacyJournalReferences.hasFutureEvent(kind, Map.of("releasedAt", midnight), now))
                .isTrue();
        assertThat(PrivacyJournalReferences.hasFutureEvent(
                        PrivacyJournalKind.RESEARCH_MAPPING_ERASED, Map.of("closedAt", later), now))
                .isTrue();
    }

    @Test
    void shouldReadBackTheErasureDateOfARemovedConnectionAndAcceptItInTheFuture() {
        var eraseAfter = Instant.parse("2026-12-29T13:00:00Z");
        Map<String, Object> refs = Map.of(
                "workspaceId", 37L, "connectionId", 9L, "eraseAfter", eraseAfter, "providerResourceCleanupOwed", true);

        assertThat(readBack(PrivacyJournalKind.CONNECTION_REMOVED, refs)).isEqualTo(refs);
        assertThat(PrivacyJournalReferences.hasFutureEvent(
                        PrivacyJournalKind.CONNECTION_REMOVED, refs, eraseAfter.minusSeconds(60)))
                .isFalse();
    }

    @Test
    void shouldAcceptTheCopyCutoffOfAnErasedChannelInTheFutureButNotItsErasure() {
        var now = Instant.parse("2026-12-19T13:00:00Z");
        var kind = PrivacyJournalKind.SLACK_CHANNEL_ERASED;
        assertThat(PrivacyJournalReferences.hasFutureEvent(
                        kind, Map.of("erasedAt", now, "copiesErasedThrough", now.plusSeconds(300)), now))
                .isFalse();
        assertThat(PrivacyJournalReferences.hasFutureEvent(kind, Map.of("erasedAt", now.plusSeconds(1)), now))
                .isTrue();
    }

    @Test
    void shouldReadBackAnAiChoiceThatPermitsLessAndRefuseCloud() {
        var decidedAt = Instant.parse("2026-12-19T13:00:00Z");
        for (String choice : List.of("NO_AI", "IN_HOUSE_ONLY")) {
            Map<String, Object> refs = Map.of("accountId", 37L, "choice", choice, "decidedAt", decidedAt);
            assertThat(readBack(PrivacyJournalKind.AI_CHOICE_NARROWED, refs)).isEqualTo(refs);
            var withWording = new HashMap<>(refs);
            withWording.put("wording", "2026-12-23");
            assertThat(readBack(PrivacyJournalKind.AI_CHOICE_NARROWED, withWording))
                    .isEqualTo(withWording);
        }

        assertThatThrownBy(() -> readBack(
                        PrivacyJournalKind.AI_CHOICE_NARROWED,
                        Map.of("accountId", 37L, "choice", "CLOUD", "decidedAt", decidedAt)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> readBack(
                        PrivacyJournalKind.AI_CHOICE_NARROWED,
                        Map.of("accountId", 37L, "choice", "NO_AI", "decidedAt", decidedAt, "wording", "latest")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldPreserveExactNativeIdentityWhenThereIsNoAccount() {
        var identity = new PersonDataRecovery.NativeIdentity("SLACK", 21L, "U123", "T123");
        Map<String, Object> refs = Map.of("identities", List.of(identity), "externalCopiesRemoved", true);

        assertThat(readBack(PrivacyJournalKind.PERSON_ERASED, refs)).isEqualTo(refs);
    }

    @Test
    void shouldReadBackTheIdentitiesOfAFactAboutAnAccountAndAcceptAFactWithoutThem() {
        var identities = List.of(
                new PersonDataRecovery.NativeIdentity(
                        "GITHUB", 21L, "42", null, Instant.parse("2026-02-01T09:30:00.123456Z")),
                new PersonDataRecovery.NativeIdentity("SLACK", 21L, "U123", "T123"));
        Map<PrivacyJournalKind, Map<String, Object>> facts = Map.of(
                PrivacyJournalKind.ACCOUNT_SUSPENDED,
                Map.of("accountId", 37L),
                PrivacyJournalKind.AI_CHOICE_NARROWED,
                Map.of("accountId", 37L, "choice", "NO_AI", "decidedAt", Instant.parse("2026-12-19T13:00:00Z")),
                PrivacyJournalKind.MEMBERSHIP_ENDED,
                Map.of("accountId", 37L, "workspaceId", 5L, "endedBy", "ADMIN"));
        facts.forEach((kind, refs) -> {
            assertThat(readBack(kind, refs)).isEqualTo(refs);
            var named = new HashMap<>(refs);
            named.put("identities", identities);
            assertThat(readBack(kind, named)).isEqualTo(named);
        });

        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.SESSION_REVOKED,
                        Map.of("accountId", 37L, "target", "ACCOUNT", "identities", identities)))
                .as("a session belongs to the account that signed in")
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"workspaceId\":37.9,\"entryId\":\"7c1e2f4a-9b3d-4e6f-8a10-5c2d7e9f1b34\"}",
                "{\"workspaceId\":\"37\",\"entryId\":\"7c1e2f4a-9b3d-4e6f-8a10-5c2d7e9f1b34\"}",
                "{\"workspaceId\":37,\"entryId\":\"not-a-uuid\"}",
                "[37]"
            })
    void shouldRefuseReferencesThatNameNoExactRecord(String refs) {
        assertThatThrownBy(() -> PrivacyJournalReferences.parse(mapper.readTree(refs), strict()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseAnUnknownFieldInANativeIdentity() {
        var refs = mapper.readTree("""
                {"identities":[{"providerType":"GITHUB","serverId":21,"subject":"42",
                 "displayName":"Private name"}],"externalCopiesRemoved":false}
                """);

        assertThatThrownBy(() -> PrivacyJournalReferences.parse(refs, strict())).isInstanceOf(RuntimeException.class);
    }

    @Test
    void shouldKeepAFactWithoutALinkTimeAsItWasAndNoticeALinkInTheFuture() {
        var now = Instant.parse("2026-12-24T18:00:00Z");
        var identity = new PersonDataRecovery.NativeIdentity("GITHUB", 21L, "42", null);
        assertThat(mapper.writeValueAsString(identity))
                .as("a hand fact without an entry ID takes its name from this text")
                .isEqualTo("""
                        {"providerType":"GITHUB","serverId":21,"subject":"42","teamId":null}""");

        assertThat(PrivacyJournalReferences.hasFutureEvent(
                        PrivacyJournalKind.ACCOUNT_SUSPENDED,
                        Map.of("accountId", 37L, "identities", List.of(identity.linkedAt(now))),
                        now))
                .isFalse();
        assertThat(PrivacyJournalReferences.hasFutureEvent(
                        PrivacyJournalKind.ACCOUNT_SUSPENDED,
                        Map.of("accountId", 37L, "identities", List.of(identity.linkedAt(now.plusSeconds(1)))),
                        now))
                .isTrue();
    }

    /** The references as the journal stores them, read back as recovery reads a manifest fact. */
    private Map<String, Object> readBack(PrivacyJournalKind kind, Map<String, Object> refs) {
        PrivacyJournalReferences.validate(kind, refs);
        var read = PrivacyJournalReferences.parse(mapper.readTree(mapper.writeValueAsString(refs)), strict());
        PrivacyJournalReferences.validate(kind, read);
        return read;
    }

    private ObjectReader strict() {
        return mapper.reader()
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
    }

    /**
     * #5447: an erasure whose listed copies are not all confirmed gone is recorded as such, never as a removal, and
     * recovery reads it back. A resolution is one of the two, never both.
     */
    @Test
    void shouldRecordAndReplayAnErasureWhoseExternalCopiesAreNotConfirmedGone() {
        var identity = new PersonDataRecovery.NativeIdentity("SLACK", 21L, "U123", "T123");
        Map<String, Object> refs = Map.of(
                "identities", List.of(identity), "externalCopiesRemoved", false, "externalCopiesUnconfirmed", true);

        assertThat(readBack(PrivacyJournalKind.PERSON_ERASED, refs)).isEqualTo(refs);
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.PERSON_ERASED,
                        Map.of(
                                "identities",
                                List.of(identity),
                                "externalCopiesRemoved",
                                false,
                                "externalCopiesUnconfirmed",
                                false)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.PERSON_ERASED,
                        Map.of(
                                "identities",
                                List.of(identity),
                                "externalCopiesRemoved",
                                true,
                                "externalCopiesUnconfirmed",
                                true)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldAcceptOnlyDistinctCopyDigestsWithAnAdministratorDecision() {
        String digest = "a".repeat(64);
        Map<String, Object> refs = Map.of(
                "identities",
                List.of(),
                "accountId",
                7L,
                "externalCopiesRemoved",
                false,
                "externalCopiesUnconfirmed",
                true,
                "copyDigests",
                List.of(digest));
        assertThat(readBack(PrivacyJournalKind.PERSON_ERASED, refs)).isEqualTo(refs);
        for (var digests : List.of(List.of(), List.of("locator"), List.of(digest, digest)))
            assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                            PrivacyJournalKind.PERSON_ERASED,
                            Map.of(
                                    "identities",
                                    List.of(),
                                    "accountId",
                                    7L,
                                    "externalCopiesRemoved",
                                    true,
                                    "copyDigests",
                                    digests)))
                    .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.PERSON_ERASED,
                        Map.of(
                                "identities",
                                List.of(),
                                "accountId",
                                7L,
                                "externalCopiesRemoved",
                                false,
                                "copyDigests",
                                List.of(digest))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseAnErasureWithNoAccountOrNativeIdentity() {
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.PERSON_ERASED,
                        Map.of("identities", List.of(), "externalCopiesRemoved", false)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid recovery references for PERSON_ERASED");
    }

    @Test
    void shouldRefuseToSwapTheRevokedSessionAndTheSessionThatStaysOpen() {
        var time = Instant.parse("2026-11-24T12:00:00Z");
        var existingSession = UUID.randomUUID();
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.SESSION_REVOKED,
                        Map.of(
                                "accountId",
                                37L,
                                "target",
                                "SESSION",
                                "through",
                                time,
                                "keepSessionId",
                                existingSession)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.SESSION_REVOKED,
                        Map.of("accountId", 37L, "target", "ACCOUNT", "through", time, "sessionId", existingSession)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseContentInARecoveryFact() {
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.RECORD_DELETED,
                        Map.of("recordId", UUID.randomUUID(), "message", "private words")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid recovery references for RECORD_DELETED");
    }
}
