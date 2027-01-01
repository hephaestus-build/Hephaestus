package de.tum.cit.aet.hephaestus.work.integrations.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests.Author;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests.Message;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests.Ref;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests.Revision;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GitHubReadTest extends BaseUnitTest {
    private static final Conversation PULL = new Conversation("example/project", 7, true, Optional.empty());
    private static final Requests.Receiver OWNER = new Requests.Receiver(1, 2);
    private final Requests.Transport transport = mock();
    private final GitHubSubjects subjects = mock();
    private final GitHubIntegration configuration = new GitHubIntegration();
    private final GitHubRead read = new GitHubRead(mock(), subjects, mock(), mock(), mock());

    @BeforeEach
    void select() {
        when(transport.principal()).thenReturn(new Requests.Principal(1, 2, 3, "github", "", "42"));
        when(subjects.find(1, 2, 44))
                .thenReturn(Optional.of(new GitHubSubjects.Subject(
                        44, "node", PULL.repository(), PULL.number(), new ItemKind(ItemKind.GITHUB_PULL_REQUEST))));
    }

    private Optional<Integration.State> current(Optional<String> thread) {
        var integration = configuration.gitHubWork(read, mock(), new GitHubObservations(), new GitHubActions(subjects));
        var client = new Requests.ConnectionClient(
                OWNER, transport, integration.connect().reads());
        return integration.current(client, "44", thread);
    }

    private static Revision revision(String node, String head) {
        return new Revision(node, "open", Instant.EPOCH, new Ref(head), new Ref("base"), 1, false, false, false);
    }

    @Test
    void aReusedNumberCannotRedirectAPendingAction() {
        when(transport.read(GitHubWorkRequests.REVISION, PULL)).thenReturn(revision("other", "same-head"));
        assertThat(current(Optional.empty())).isEmpty();
    }

    @Test
    void followsTheHeadOfTheSelectedNode() {
        when(transport.read(GitHubWorkRequests.REVISION, PULL))
                .thenReturn(revision("node", "old"), revision("node", "new"));
        assertThat(current(Optional.empty()).orElseThrow().version()).isEqualTo("old");
        assertThat(current(Optional.empty()).orElseThrow().version()).isEqualTo("new");
    }

    @Test
    void anEditChangesTheGuardEvenWhenTheCommentIdAndHeadStayTheSame() {
        when(transport.read(GitHubWorkRequests.REVISION, PULL)).thenReturn(revision("node", "same"));
        var root = new Message(5, new Author(42), "Check the test", null, null);
        var reply = new Message(6, new Author(7), "Why?", null, 5L);
        var edit = new Message(6, new Author(7), "Fixed", null, 5L);
        when(transport.read(GitHubRequests.MESSAGES, PULL))
                .thenReturn(List.of(root, reply))
                .thenReturn(List.of(root, edit))
                .thenReturn(List.of(edit));
        var original = current(Optional.of("5")).orElseThrow();
        var changed = current(Optional.of("5")).orElseThrow();
        assertThat(changed).isNotEqualTo(original);
        assertThat(changed.toString()).doesNotContain("Fixed");
        assertThat(current(Optional.of("5"))).isEmpty();
    }
}
