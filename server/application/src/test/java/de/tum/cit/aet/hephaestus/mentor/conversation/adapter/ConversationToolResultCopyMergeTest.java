package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextChanges;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationSandboxCopies;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.PersonChannelWorkspaces;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFactsQuery;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * #5258: a resumed erasure's selection holds the frozen row and the row found since for the same workspace. The copy
 * store reads them as one workspace with the sandboxes of both.
 */
@Tag("unit")
class ConversationToolResultCopyMergeTest {
    private static final UUID FROZEN = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID FOUND_SINCE = UUID.fromString("00000000-0000-0000-0000-000000000002");

    private final ConversationSandboxCopies sandboxes = mock(ConversationSandboxCopies.class);
    private final ConversationToolResultCopyPersonDataStore store = new ConversationToolResultCopyPersonDataStore(
            mock(NamedParameterJdbcTemplate.class),
            JsonMapper.builder().build(),
            mock(ConversationRedaction.class),
            mock(ConversationContextChanges.class),
            mock(ConversationContextFence.class),
            sandboxes,
            mock(WorkspaceMemberships.class),
            mock(PersonChannelWorkspaces.class),
            Optional.empty(),
            mock(ConversationBasis.class),
            mock(RecordedScmWork.class),
            mock(ResultFactsQuery.class));

    @Test
    void shouldDeleteTheSandboxesOfBothRowsOfAWorkspaceWhenAResumedSelectionHoldsTwo() {
        var resumed = new PersonDataSelection(List.of(
                row(1, true, "[\"" + FROZEN + "\"]"), row(1, false, "[\"" + FOUND_SINCE + "\"]"), row(2, false, "[]")));

        store.prepareErasure(resumed, new PersonScope(null, List.of(), List.of()));

        verify(sandboxes).erase(Map.of(1L, Set.of(FROZEN, FOUND_SINCE), 2L, Set.of()));
    }

    private static PersonDataSelection.RowKey row(long workspace, boolean broad, String sandboxIds) {
        return new PersonDataSelection.RowKey(Map.of(
                "workspace_id",
                Long.toString(workspace),
                "broad",
                Boolean.toString(broad),
                "outline_sources",
                "[]",
                "sandbox_ids",
                sandboxIds));
    }
}
