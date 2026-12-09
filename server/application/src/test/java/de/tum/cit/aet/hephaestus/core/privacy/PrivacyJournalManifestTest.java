package de.tum.cit.aet.hephaestus.core.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ResearchSubjectReference;
import java.time.Instant;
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
        Map<String, Object> refs = Map.of("workspaceId", 37L, "entryId", UUID.randomUUID());

        assertThat(readBack(PrivacyJournalKind.ENTRY_DELETED, refs)).isEqualTo(refs);
    }

    @Test
    void shouldReplayOnlyTheWithdrawnFlagAndKeepItsNoteOutOfTheManifest() {
        Map<String, Object> refs = Map.of(
                "workspaceId", 37L, "flagId", UUID.randomUUID(), "decidedAt", Instant.parse("2026-12-06T00:00:00Z"));
        var kind = PrivacyJournalKind.FEEDBACK_FLAG_WITHDRAWN;
        assertThat(readBack(kind, refs)).isEqualTo(refs);
        assertThat(RecoveryOrder.STEPS).contains(kind);
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        kind,
                        Map.of(
                                "workspaceId",
                                37L,
                                "flagId",
                                UUID.randomUUID(),
                                "decidedAt",
                                Instant.EPOCH,
                                "note",
                                "Private")))
                .isInstanceOf(IllegalArgumentException.class);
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
        assertThat(readBack(PrivacyJournalKind.RESEARCH_MAPPING_ERASED, closure))
                .isEqualTo(closure);
    }

    @Test
    void shouldPreserveExactNativeIdentityWhenThereIsNoAccount() {
        var identity = new PersonDataRecovery.NativeIdentity("SLACK", "https://slack.example.test", "U123", "T123");
        Map<String, Object> refs = Map.of("identities", List.of(identity), "externalCopiesRemoved", true);

        assertThat(readBack(PrivacyJournalKind.PERSON_ERASED, refs)).isEqualTo(refs);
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
                {"identities":[{"providerType":"GITHUB","serverUrl":"https://github.com","subject":"42",
                 "displayName":"Private name"}],"externalCopiesRemoved":false}
                """);

        assertThatThrownBy(() -> PrivacyJournalReferences.parse(refs, strict())).isInstanceOf(RuntimeException.class);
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
        var identity = new PersonDataRecovery.NativeIdentity("SLACK", "https://slack.example.test", "U123", "T123");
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
                        PrivacyJournalKind.ENTRY_DELETED,
                        Map.of("workspaceId", 37L, "entryId", UUID.randomUUID(), "message", "private words")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid recovery references for ENTRY_DELETED");
    }
}
