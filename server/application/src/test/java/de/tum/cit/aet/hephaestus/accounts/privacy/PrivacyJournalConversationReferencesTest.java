package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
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

    private Map<String, Object> parse(String json) {
        var refs = PrivacyJournalReferences.parse(mapper.readTree(json), mapper.reader());
        PrivacyJournalReferences.validate(KIND, refs);
        return refs;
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
        var earlier = UUID.fromString("00000000-0000-4000-8000-000000000003");
        assertThat(RecoveryOrder.recordDeletions(List.of(
                        new PersonDataRecovery.Replay(ENTRY, kind, refs, THROUGH, null),
                        new PersonDataRecovery.Replay(earlier, kind, Map.of("recordId", earlier), THROUGH, null))))
                .containsExactly(ENTRY, joined, earlier);

        for (var wrong : List.<Object>of(List.of(), List.of("text"), joined))
            assertThatThrownBy(() ->
                            PrivacyJournalReferences.validate(kind, Map.of("recordId", ENTRY, "joinedIds", wrong)))
                    .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldNameTheConversationOfASessionAndItsMessageByIdOnly() {
        assertThat(parse("""
                {"workspaceId":3,"accountId":4,"through":"2026-01-02T03:04:05Z","conversation":"main","message":"m-1"}
                """)).containsEntry("conversation", "main").containsEntry("message", "m-1");
        assertThatThrownBy(() -> parse("""
                {"workspaceId":3,"accountId":4,"through":"2026-01-02T03:04:05Z","conversation":"two words"}
                """)).isInstanceOf(IllegalArgumentException.class);
    }
}
