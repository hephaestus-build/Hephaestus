package de.tum.cit.aet.hephaestus.core.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationEntriesDeleted;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationEntriesDeleted.Reason;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** What a fact about deleted conversation rows may name, and how a large delete splits into facts. */
class PrivacyJournalConversationReferencesTest extends BaseUnitTest {

    private static final PrivacyJournalKind KIND = PrivacyJournalKind.CONVERSATION_ENTRIES_DELETED;
    private static final UUID ID = UUID.randomUUID();

    @Test
    void shouldAdmitThePersonsMentorRowsWithNoWorkspaceAndLegacyRowsWithTheirs() {
        var personal = ConversationEntriesDeleted.mentor(null, List.of(ID), List.of(ID), List.of(ID), List.of(ID));
        var legacy = ConversationEntriesDeleted.legacy(3L, List.of(ID), List.of(), List.of());

        for (var refs : personal.facts(Reason.PERSON_DELETE)) {
            assertThat(refs).doesNotContainKey("workspaceId").containsEntry("reason", "PERSON_DELETE");
            assertThatCode(() -> PrivacyJournalReferences.validate(KIND, refs)).doesNotThrowAnyException();
        }
        for (var refs : legacy.facts(Reason.SOURCE_ENDED)) {
            assertThat(refs).containsEntry("workspaceId", 3L).containsEntry("entryIds", List.of(ID));
            assertThatCode(() -> PrivacyJournalReferences.validate(KIND, refs)).doesNotThrowAnyException();
        }
    }

    @Test
    void shouldRefuseALegacyListWithoutItsWorkspaceNoIdTooManyIdsOrAnUnknownReason() {
        for (Map<String, Object> refs : List.<Map<String, Object>>of(
                Map.of("reason", "PERSON_DELETE", "entryIds", List.of(ID)),
                Map.of("reason", "PERSON_DELETE", "workspaceId", 3L),
                Map.of("reason", "PERSON_DELETE", "mentorMessageIds", List.of()),
                Map.of("reason", "PERSON_DELETE", "mentorMessageIds", ids(ConversationEntriesDeleted.MAX_IDS + 1)),
                Map.of("reason", "CONSENT_WITHDRAWN", "mentorMessageIds", List.of(ID)),
                Map.of("reason", "PERSON_DELETE", "mentorMessageIds", List.of(7L)),
                Map.of("reason", "PERSON_DELETE", "accountId", 57L, "mentorMessageIds", List.of(ID)))) {
            assertThatThrownBy(() -> PrivacyJournalReferences.validate(KIND, refs))
                    .as("%s", refs)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatIllegalArgumentException()
                .as("legacy rows belong to a workspace")
                .isThrownBy(() -> new ConversationEntriesDeleted(
                        null, List.of(ID), List.of(), List.of(), List.of(), List.of(), List.of(), List.of()));
    }

    @Test
    void shouldSplitALargeDeleteIntoFactsOfAtMostTheLimitAndRecordNothingForNoId() {
        List<UUID> messages = ids(ConversationEntriesDeleted.MAX_IDS);
        var deletion = ConversationEntriesDeleted.mentor(null, messages, List.of(ID), List.of(), List.of());

        var facts = deletion.facts(Reason.PERSON_DELETE);

        assertThat(facts).hasSize(2);
        assertThat(facts.getFirst()).containsEntry("mentorMessageIds", messages).doesNotContainKey("mentorPlaceIds");
        assertThat(facts.getLast()).containsEntry("mentorPlaceIds", List.of(ID)).doesNotContainKey("mentorMessageIds");
        facts.forEach(refs -> PrivacyJournalReferences.validate(KIND, refs));
        assertThat(ConversationEntriesDeleted.mentor(null, List.of(), List.of(), List.of(), List.of())
                        .facts(Reason.PERSON_DELETE))
                .isEmpty();
    }

    @Test
    void shouldReadTheStoredListsBackAsIds() {
        var mapper = JsonMapper.builder().build();
        var refs = ConversationEntriesDeleted.legacy(3L, List.of(ID), List.of(ID), List.of(ID))
                .facts(Reason.PERSON_DELETE)
                .getFirst();

        var parsed = PrivacyJournalReferences.parse(mapper.valueToTree(refs), mapper.reader());

        assertThat(parsed)
                .containsEntry("workspaceId", 3L)
                .containsEntry("entryIds", List.of(ID))
                .containsEntry("residueIds", List.of(ID))
                .containsEntry("conversationIds", List.of(ID));
        assertThatCode(() -> PrivacyJournalReferences.validate(KIND, parsed)).doesNotThrowAnyException();
    }

    private static List<UUID> ids(int count) {
        return IntStream.range(0, count).mapToObj(i -> UUID.randomUUID()).toList();
    }
}
