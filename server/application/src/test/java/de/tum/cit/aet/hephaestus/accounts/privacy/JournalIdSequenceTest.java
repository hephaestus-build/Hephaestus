package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ResearchSubjectReference;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class JournalIdSequenceTest {

    @Test
    void shouldFindEveryWholeNumberIdThatAFactNames() {
        Map<String, Object> refs = new HashMap<>(Map.of(
                "accountId", 1L,
                "workspaceId", 2L,
                "connectionId", 3L,
                "repositoryId", 4L,
                "monitorId", 5L,
                "itemId", 6L,
                "messageId", 7L,
                "consentId", 8L,
                "loginProviderId", 9L,
                "nativeId", 900L));
        refs.put("entryId", UUID.randomUUID());

        assertThat(named(refs))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        JournalIdSequence.ACCOUNT, 1L,
                        JournalIdSequence.WORKSPACE, 2L,
                        JournalIdSequence.CONNECTION, 3L,
                        JournalIdSequence.TOOL_ROW, 5L,
                        JournalIdSequence.ITEM, 6L,
                        JournalIdSequence.SLACK_MESSAGE, 7L,
                        JournalIdSequence.CONSENT_DECISION, 8L,
                        JournalIdSequence.LOGIN_PROVIDER, 9L));
    }

    @Test
    void shouldFindTheAccountsAndConsentDecisionsThatAReleaseNames() {
        Map<String, Object> refs = Map.of(
                "workspaceId",
                2L,
                "subjectLinks",
                List.of(
                        new ResearchSubjectReference(40L, "row-1", 17L),
                        new ResearchSubjectReference(41L, "row-2", 16L)));

        assertThat(named(refs))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        JournalIdSequence.WORKSPACE, 2L,
                        JournalIdSequence.ACCOUNT, 41L,
                        JournalIdSequence.CONSENT_DECISION, 17L));
    }

    @Test
    void shouldFindTheHighestConnectionThatAnErasedNamespaceLists() {
        assertThat(named(Map.of("workspaceId", 2L, "connectionIds", List.of(12L, 11L))))
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of(JournalIdSequence.WORKSPACE, 2L, JournalIdSequence.CONNECTION, 12L));
    }

    @Test
    void shouldIgnoreAnItemThatAUuidNames() {
        assertThat(named(Map.of("itemId", UUID.randomUUID()))).isEmpty();
    }

    /** A stored fact names the sequence of the Slack messages by the name that their table had. */
    @Test
    void shouldKeepTheStoredNameOfASequenceWhenItsTableMovedToTheSchemaOfItsTool() {
        assertThat(JournalIdSequence.SLACK_MESSAGE.mark()).isEqualTo("slack_message");
        assertThat(JournalIdSequence.SLACK_MESSAGE.highest()).contains("FROM slack.message)");
        assertThat(JournalIdSequence.SLACK_MESSAGE.sequence()).isEqualTo("slack.message_id_seq");
        assertThat(JournalIdSequence.ACCOUNT.sequence()).isEqualTo("public.account_id_seq");
    }

    @Test
    void shouldKeepTheHighestMarkOfEachSequence() {
        Map<JournalIdSequence, Long> highest = new EnumMap<>(JournalIdSequence.class);

        JournalIdSequence.merge(highest, Map.of("account", 30L, "slack_message", 900L));
        JournalIdSequence.merge(highest, Map.of("account", 50L, "slack_message", 800L));
        JournalIdSequence.merge(highest, null);

        assertThat(highest)
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of(JournalIdSequence.ACCOUNT, 50L, JournalIdSequence.SLACK_MESSAGE, 900L));
    }

    /** A fact of an earlier release marks the two sequences that the rows of GitLab and GitHub had. */
    @Test
    void shouldTakeTheHighestOfTheEarlierAndTheSharedMarkOfAToolRow() {
        Map<JournalIdSequence, Long> earlier = new EnumMap<>(JournalIdSequence.class);
        JournalIdSequence.merge(earlier, Map.of("repository", 310L, "repository_to_monitor", 412L));
        Map<JournalIdSequence, Long> both = new EnumMap<>(earlier);
        JournalIdSequence.merge(both, Map.of("tool_row", 9_000L));
        JournalIdSequence.merge(both, Map.of("repository", 311L));

        assertThat(earlier).containsExactlyEntriesOf(Map.of(JournalIdSequence.TOOL_ROW, 412L));
        assertThat(both).containsExactlyEntriesOf(Map.of(JournalIdSequence.TOOL_ROW, 9_000L));
    }

    @Test
    void shouldRefuseAMarkThatNamesNoKnownSequence() {
        Map<JournalIdSequence, Long> highest = new EnumMap<>(JournalIdSequence.class);

        assertThatThrownBy(() -> JournalIdSequence.merge(highest, Map.of("account_id_seq", 3L)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseAMarkBelowOne() {
        Map<JournalIdSequence, Long> highest = new EnumMap<>(JournalIdSequence.class);

        assertThatThrownBy(() -> JournalIdSequence.merge(highest, Map.of("workspace", 0L)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Map<JournalIdSequence, Long> named(Map<String, Object> refs) {
        Map<JournalIdSequence, Long> ids = new EnumMap<>(JournalIdSequence.class);
        JournalIdSequence.named(refs, (sequence, id) -> ids.merge(sequence, id, Math::max));
        return ids;
    }
}
