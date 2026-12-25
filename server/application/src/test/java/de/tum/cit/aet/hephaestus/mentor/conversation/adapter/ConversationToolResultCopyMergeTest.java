package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import tools.jackson.databind.json.JsonMapper;

/**
 * #5258: a resumed erasure's selection holds the frozen row and the row found since for the same workspace. The copy
 * store reads them as one workspace with the sandboxes and the repositories of both.
 */
@Tag("unit")
class ConversationToolResultCopyMergeTest {
    private static final UUID FROZEN = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID FOUND_SINCE = UUID.fromString("00000000-0000-0000-0000-000000000002");

    /** The recorded answers by the repository that each read. */
    private static final Map<Long, UUID> READERS = Map.of(
            7L, UUID.fromString("00000000-0000-0000-0000-000000000007"),
            8L, UUID.fromString("00000000-0000-0000-0000-000000000008"));

    /** A tool result that may copy anyone's data, of an attempt with a complete record. */
    private static final UUID RECORDED_RESULT = UUID.fromString("00000000-0000-0000-0000-000000000009");

    private final List<UUID> redacted = new ArrayList<>();
    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final ConversationRedaction redaction = mock(ConversationRedaction.class);
    private final ConversationSandboxCopies sandboxes = mock(ConversationSandboxCopies.class);
    private final ConversationBasis basis = mock(ConversationBasis.class);
    private final ConversationToolResultCopyPersonDataStore store = new ConversationToolResultCopyPersonDataStore(
            jdbc,
            JsonMapper.builder().build(),
            redaction,
            mock(ConversationContextChanges.class),
            mock(ConversationContextFence.class),
            sandboxes,
            mock(WorkspaceMemberships.class),
            mock(PersonChannelWorkspaces.class),
            Optional.empty(),
            basis,
            mock(RecordedScmWork.class),
            mock(StoredResults.class));

    @BeforeEach
    void storeAnswers() {
        when(basis.entriesThatReadSources(eq(1L), eq(SourceKind.REPOSITORY), any()))
                .thenAnswer(call -> call.<Collection<Long>>getArgument(2).stream()
                        .map(READERS::get)
                        .toList());
        when(jdbc.query(anyString(), any(SqlParameterSource.class), ArgumentMatchers.<RowMapper<UUID>>any()))
                .thenAnswer(call -> Boolean.TRUE.equals(
                                call.<SqlParameterSource>getArgument(1).getValue("unrecorded"))
                        ? List.of()
                        : List.of(RECORDED_RESULT));
        when(redaction.redactWithReaders(any())).thenAnswer(call -> {
            redacted.addAll(call.getArgument(0));
            return Set.of();
        });
        doAnswer(call -> {
                    redacted.addAll(call.getArgument(0));
                    return null;
                })
                .when(redaction)
                .redactWithDerived(any());
    }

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

        assertThat(redacted).containsExactlyInAnyOrderElementsOf(READERS.values());
    }

    /** The commits can be gone by the time of the fresh row, so its repositories may lack one of the person. */
    @Test
    void shouldNotTrustTheRepositoriesFoundSinceWhenThePreviousReleaseFrozeTheSelection() {
        store.erase(
                new PersonDataSelection(List.of(row(1, true, "[]"), withRepositories("[8]"))),
                new PersonScope(null, List.of(), List.of(5L)));

        assertThat(redacted).as("as before the records").containsExactly(RECORDED_RESULT);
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
