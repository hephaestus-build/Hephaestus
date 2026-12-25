package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.conversation.BasisSourceEdge.SourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextChanges;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationSandboxCopies;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.PersonChannelWorkspaces;
import de.tum.cit.aet.hephaestus.reviews.spi.StoredResults;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.HashMap;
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
 * store reads them as one workspace with the sandboxes and the repositories of both.
 */
@Tag("unit")
class ConversationToolResultCopyMergeTest {
    private static final UUID FROZEN = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID FOUND_SINCE = UUID.fromString("00000000-0000-0000-0000-000000000002");

    private final ConversationSandboxCopies sandboxes = mock(ConversationSandboxCopies.class);
    private final ConversationBasis basis = mock(ConversationBasis.class);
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
            basis,
            mock(RecordedScmWork.class),
            mock(StoredResults.class));

    @Test
    void shouldDeleteTheSandboxesOfBothRowsOfAWorkspaceWhenAResumedSelectionHoldsTwo() {
        var resumed = new PersonDataSelection(List.of(
                row(1, true, "[\"" + FROZEN + "\"]"), row(1, false, "[\"" + FOUND_SINCE + "\"]"), row(2, false, "[]")));

        store.prepareErasure(resumed, new PersonScope(null, List.of(), List.of()));

        verify(sandboxes).erase(Map.of(1L, Set.of(FROZEN, FOUND_SINCE), 2L, Set.of()));
    }

    @Test
    void shouldTakeTheAnswersThatReadARepositoryOfEitherRow() {
        store.erase(
                new PersonDataSelection(List.of(withRepositories("[7]"), withRepositories("[8]"))),
                new PersonScope(null, List.of(), List.of()));

        verify(basis).entriesThatReadSources(1L, SourceKind.REPOSITORY, Set.of(7L, 8L));
    }

    /** The commits can be gone by the time of the fresh row, so its repositories may lack one of the person. */
    @Test
    void shouldNotTrustTheRepositoriesFoundSinceWhenThePreviousReleaseFrozeTheSelection() {
        store.erase(
                new PersonDataSelection(List.of(row(1, true, "[]"), withRepositories("[8]"))),
                new PersonScope(null, List.of(), List.of(5L)));

        verify(basis, never()).entriesThatReadSources(anyLong(), eq(SourceKind.REPOSITORY), any());
        verify(basis).forgetPeople(1L, List.of(5L));
    }

    private static PersonDataSelection.RowKey withRepositories(String repositories) {
        var columns = new HashMap<>(row(1, true, "[]").columns());
        columns.put("repositories", repositories);
        return new PersonDataSelection.RowKey(columns);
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
