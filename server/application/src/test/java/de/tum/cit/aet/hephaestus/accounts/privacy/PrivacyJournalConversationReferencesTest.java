package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** What a fact about a deleted conversation names, and what a restore replays from it. */
class PrivacyJournalConversationReferencesTest extends BaseUnitTest {

    private static final PrivacyJournalKind KIND = PrivacyJournalKind.CONVERSATION_DELETED;
    private static final UUID ENTRY = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final Instant THROUGH = Instant.parse("2026-01-02T03:04:05.000006Z");

    private final ObjectMapper mapper = new ObjectMapper();

    private Map<String, Object> parsed(String json) {
        var refs = PrivacyJournalReferences.parse(mapper.readTree(json), mapper.reader());
        PrivacyJournalReferences.validate(KIND, refs);
        return refs;
    }

    private static PersonDataRecovery.ConversationDeletion replayed(Map<String, Object> refs) {
        return RecoveryOrder.conversationDeletions(List.of(new PersonDataRecovery.Replay(ENTRY, KIND, refs, THROUGH)))
                .getFirst();
    }

    @Test
    void shouldKeepTheFirstSafeRevisionInTheJournalAndRecoveryLog() {
        var kind = PrivacyJournalKind.ENTRY_DELETED;
        var refs = PrivacyJournalReferences.parse(mapper.readTree("""
                {"workspaceId":3,"accountId":4,"entryId":"00000000-0000-4000-8000-000000000001","beforeRevision":2}
                """), mapper.reader());
        PrivacyJournalReferences.validate(kind, refs);
        assertThat(PrivacyJournalReferences.logTargetIds(refs)).isEqualTo(refs);
        assertThat(RecoveryOrder.messageDeletions(List.of(new PersonDataRecovery.Replay(ENTRY, kind, refs, THROUGH))))
                .containsExactly(new PersonDataRecovery.MessageDeletion(3, ENTRY, 2L));
    }

    @Test
    void shouldRejectAnEditWithoutAnAuthorOrWithAnInvalidRevision() {
        var kind = PrivacyJournalKind.ENTRY_DELETED;
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        kind, Map.of("workspaceId", 3L, "entryId", ENTRY, "beforeRevision", 1L)))
                .isInstanceOf(IllegalArgumentException.class);
        for (String revision : List.of("0", "-1", "2147483648", "1.5", "\"1\"", "null")) {
            assertThatThrownBy(() -> {
                        var refs = PrivacyJournalReferences.parse(
                                mapper.readTree("""
                        {"workspaceId":3,"accountId":4,"entryId":"00000000-0000-4000-8000-000000000001","beforeRevision":%s}
                        """.formatted(revision)), mapper.reader());
                        PrivacyJournalReferences.validate(kind, refs);
                    })
                    .as(revision)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void shouldReplayARemovedRecordWithEachRecordThatItTookInAlsoFromTheLogs() {
        var kind = PrivacyJournalKind.RECORD_DELETED;
        var joined = UUID.fromString("00000000-0000-4000-8000-000000000002");
        var refs = PrivacyJournalReferences.parse(mapper.readTree("""
                {"recordId":"00000000-0000-4000-8000-000000000001","joinedIds":["00000000-0000-4000-8000-000000000002"]}
                """), mapper.reader());
        PrivacyJournalReferences.validate(kind, refs);
        assertThat(PrivacyJournalReferences.logTargetIds(refs)).isEqualTo(refs);
        // A fact that an earlier release recorded names one record.
        var earlier = UUID.fromString("00000000-0000-4000-8000-000000000003");
        assertThat(RecoveryOrder.recordDeletions(List.of(
                        new PersonDataRecovery.Replay(ENTRY, kind, refs, THROUGH),
                        new PersonDataRecovery.Replay(earlier, kind, Map.of("recordId", earlier), THROUGH))))
                .containsExactly(ENTRY, joined, earlier);

        for (var wrong : List.<Object>of(List.of(), List.of("text"), joined))
            assertThatThrownBy(() ->
                            PrivacyJournalReferences.validate(kind, Map.of("recordId", ENTRY, "joinedIds", wrong)))
                    .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldReplayTheErasedEntriesThatTheFactNames() {
        var deletion = replayed(parsed("""
                {"workspaceId":3,"accountId":4,"through":"2026-01-02T03:04:05.000006Z",
                 "entryIds":["00000000-0000-4000-8000-000000000001"]}
                """));

        assertThat(deletion).isEqualTo(new PersonDataRecovery.ConversationDeletion(3, 4, THROUGH, List.of(ENTRY)));
    }

    @Test
    void shouldReplayByTimeWhenAFactWrittenFromTheLogsNamesNoEntries() {
        var deletion = replayed(parsed("""
                {"workspaceId":3,"accountId":4,"through":"2026-01-02T03:04:05.000006Z"}
                """));

        assertThat(deletion.entryIds()).isNull();
    }

    @Test
    void shouldNameTheConversationOfASessionAndItsMessageByIdOnly() {
        assertThat(parsed("""
                {"workspaceId":3,"accountId":4,"through":"2026-01-02T03:04:05Z","conversation":"main","message":"m-1"}
                """)).containsEntry("conversation", "main").containsEntry("message", "m-1");
        assertThatThrownBy(() -> parsed("""
                {"workspaceId":3,"accountId":4,"through":"2026-01-02T03:04:05Z","conversation":"two words"}
                """)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseEntryIdsThatAreNotAListOfIds() {
        for (String ids : List.of("\"00000000-0000-4000-8000-000000000001\"", "[7]", "[\"seven\"]")) {
            assertThatThrownBy(() -> parsed(
                            "{\"workspaceId\":3,\"accountId\":4,\"through\":\"2026-01-02T03:04:05Z\",\"entryIds\":"
                                    + ids + "}"))
                    .as(ids)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
