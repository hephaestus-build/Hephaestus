package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabNotes;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabNotes.Author;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabNotes.Discussion;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabNotes.Note;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests.Revision;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GitLabReadTest extends BaseUnitTest {
    private static final Requests.Receiver OWNER = new Requests.Receiver(1, 2);
    private static final GitLabSelection.Work WORK = new GitLabSelection.Work(OWNER, "4", "gitlab.merge_request",
            44, 33, "org/repo", 12, 88, 77, "head", "now", "Fix", "", Set.of());
    private final Requests.Transport transport = mock();
    private final GitLabSelection selection = mock();
    private final GitLabRead read = new GitLabRead(selection, mock(), mock(), mock());

    @BeforeEach
    void select() {
        when(transport.principal()).thenReturn(new Requests.Principal(1, 2, 3, "gitlab", "", "42"));
        when(selection.current(OWNER, 4)).thenReturn(Optional.of(WORK));
    }

    private Optional<Integration.State> current(Optional<String> thread) {
        var integration = new GitLabIntegration().gitLabWork(read, selection, new GitLabObservations(), new GitLabActions(selection));
        return integration.current(new Requests.ConnectionClient(OWNER, transport, integration.connect().reads()), "4", thread);
    }

    private static Revision revision(long id, boolean hidden) {
        return new Revision(id, 33, 12, "opened", "head", false, hidden, false, Instant.EPOCH, "1", null);
    }

    @Test
    void aReusedNumberOrConfidentialWorkCannotRedirectAnAction() {
        when(transport.read(GitLabWorkRequests.REVISION, WORK.subject()))
                .thenReturn(revision(55, false), revision(44, true), revision(44, false));
        assertThat(current(Optional.empty())).isEmpty();
        assertThat(current(Optional.empty())).isEmpty();
        assertThat(current(Optional.empty()).orElseThrow().version()).isEqualTo("head");
    }

    @Test
    void aThreadEditChangesTheGuardAndInternalRepliesCloseAccess() {
        when(transport.read(GitLabWorkRequests.REVISION, WORK.subject())).thenReturn(revision(44, false));
        var author = new Author(42, true);
        var original = new Note(6, author, "Check the test", false, false, 44);
        var edit = new Note(6, author, "Fixed", false, false, 44);
        var hidden = new Note(7, author, "Private", true, false, 44);
        when(transport.read(GitLabNotes.DISCUSSIONS, WORK.subject()))
                .thenReturn(List.of(new Discussion("thread", List.of(original))))
                .thenReturn(List.of(new Discussion("thread", List.of(edit))))
                .thenReturn(List.of(new Discussion("thread", List.of(edit, hidden))));
        var first = current(Optional.of("thread")).orElseThrow();
        assertThat(current(Optional.of("thread")).orElseThrow().lastMessage()).isNotEqualTo(first.lastMessage());
        assertThat(current(Optional.of("thread"))).isEmpty();
    }
}
