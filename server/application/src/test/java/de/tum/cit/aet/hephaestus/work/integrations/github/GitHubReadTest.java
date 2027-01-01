package de.tum.cit.aet.hephaestus.work.integrations.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads;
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
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GitHubReadTest extends BaseUnitTest {
    private static final Conversation PULL = new Conversation("example/project", 7, true, Optional.empty());
    private static final Requests.Receiver OWNER = new Requests.Receiver(1, 2);
    private final Requests.Transport transport = mock();
    private final GitHubSubjects subjects = mock();
    private final GitHubIntegration configuration = new GitHubIntegration();
    private final GitHubRead read = new GitHubRead(mock(), mock(), mock(), subjects, mock(), mock(), mock());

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
        var root = new Message(5, new Author(42), "Check the test", null, null, Instant.EPOCH);
        var reply = new Message(6, new Author(7), "Why?", null, 5L, Instant.EPOCH);
        var edit = new Message(6, new Author(7), "Fixed", null, 5L, Instant.EPOCH);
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

    @Test
    void opensOnlyTheReplyOnTheSelectedPullAndInvalidatesAnEditedOrErasedAnswer() {
        var clients = mock(ConnectionClients.class);
        var removals = mock(Removals.class);
        var selection = mock(GitHubSelection.class);
        ItemReads.ItemAccess<GitHubSelection.Scope> access = mock();
        var provider = new GitHubRead(
                mock(),
                mock(),
                selection,
                subjects,
                mock(),
                new GitHubDiscussion(clients, removals, selection),
                mock());
        assertThat(Objects.requireNonNull(provider.kinds().get(ItemKind.GITHUB_PULL_REQUEST))
                        .independentVersions())
                .contains("discussion");
        var client = new Requests.ConnectionClient(OWNER, transport, configuration.reads());
        when(clients.open(OWNER)).thenReturn(client);
        var work = new GitHubSelection.Work(
                OWNER,
                "44",
                ItemKind.GITHUB_PULL_REQUEST,
                "node",
                PULL.repository(),
                PULL.number(),
                7,
                8,
                "head",
                "now",
                "Fix",
                "",
                Set.of(),
                "OPEN",
                Instant.EPOCH,
                null,
                null,
                null,
                "base");
        when(selection.one(access, "44", true)).thenReturn(Optional.of(work));
        when(selection.one(access, "44", false)).thenReturn(Optional.of(work));
        when(selection.times(work)).thenReturn(Map.of("review:6", new GitHubSelection.Times(Instant.EPOCH, null)));
        var description = (ItemParts.Content) provider.open(access, work.address());
        assertThat(description.value().parts())
                .extracting(part -> part.place())
                .containsExactly("title", "body", "state", "createdAt");
        assertThat(provider.open(access, work.address().at("before"))).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        when(transport.read(GitHubWorkRequests.REVISION, PULL)).thenReturn(revision("node", "head"));
        var issue = new Conversation(PULL.repository(), PULL.number(), false, Optional.empty());
        when(transport.read(GitHubRequests.MESSAGES, issue)).thenReturn(List.of());
        when(transport.read(GitHubRequests.MESSAGES, PULL)).thenReturn(List.of());
        var discussion =
                new ItemParts.Address(work.kind(), work.id(), "discussion", Optional.empty(), Optional.empty());
        var empty = (ItemParts.Content) provider.open(access, discussion);
        assertThat(empty.gap()).isEmpty();
        assertThat(empty.value().parts()).isEmpty();
        var root = new Message(5, new Author(42), "Check the test", null, null, Instant.EPOCH);
        var reply = new Message(6, new Author(7), "The description explains the limit.", null, 5L, Instant.EPOCH);
        var edit = new Message(6, new Author(7), "Changed", null, 5L, Instant.EPOCH);
        when(transport.read(GitHubRequests.MESSAGES, PULL))
                .thenReturn(List.of(root, reply))
                .thenReturn(List.of(root, reply))
                .thenReturn(List.of(root, reply))
                .thenReturn(List.of(root, edit));
        var whole = (ItemParts.Content) provider.open(access, discussion);
        assertThat(whole.gap()).isEmpty();
        assertThat(whole.value().parts()).allMatch(field -> field.byline() != null);
        assertThat(whole.value().parts()).extracting(part -> part.place()).contains("review:5:body", "review:6:body");
        var member = new ItemParts.Address(
                ItemKind.GITHUB_PULL_REQUEST, "44", "discussion", Optional.of("review:6"), Optional.empty());
        var answer = (ItemParts.Content) provider.open(access, member);
        assertThat(answer.value().parts())
                .extracting(part -> part.place())
                .containsExactly("thread", "author", "createdAt", "body");
        assertThat(answer.value().parts().getLast().content()).isEqualTo(reply.body());
        assertThat(answer.value().parts()).allMatch(field -> field.byline() != null);
        assertThat(answer.writers()).containsExactly(new PersonIdentity(3, "7", null));
        var pinned = member.at(answer.value().version());
        assertThat(provider.query(access, new ItemParts.Search(member, "limit", new ItemParts.Page(0, 10)))
                        .items())
                .containsExactly(pinned);
        assertThat(provider.open(access, pinned)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        when(transport.read(GitHubRequests.MESSAGES, issue))
                .thenReturn(List.of(new Message(9, new Author(42), null, null, null, null)));
        var partial = (ItemParts.Content) provider.open(access, discussion);
        assertThat(partial.gap()).contains(ItemParts.Gap.INCOMPLETE);
        assertThat(partial.value().parts()).extracting(part -> part.place()).contains("review:5:body");
        when(removals.isRemoved(3, "7", null)).thenReturn(true);
        assertThat(provider.open(access, member)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
    }

    @Test
    void followsOnlyReferencesVisibleThroughTheSelectedConnection() {
        var selection = mock(GitHubSelection.class);
        var provider = new GitHubRead(mock(), mock(), selection, subjects, mock(), mock(), mock());
        ItemReads.ItemAccess<GitHubSelection.Scope> access = mock();
        var source = new GitHubSelection.Work(
                OWNER,
                "44",
                ItemKind.GITHUB_PULL_REQUEST,
                "node",
                "group/app",
                3,
                7,
                8,
                "head",
                "now",
                "Fix #17",
                "Also GROUP/API#6, #17 and a hidden #88",
                Set.of(),
                "OPEN",
                Instant.EPOCH,
                null,
                null,
                null,
                "base");
        var target = new GitHubSelection.Work(
                OWNER,
                "45",
                ItemKind.GITHUB_ISSUE,
                "other",
                "group/app",
                17,
                8,
                8,
                "now",
                "now",
                "Issue",
                "",
                Set.of(),
                "OPEN",
                Instant.EPOCH,
                null,
                null,
                null,
                null);
        when(selection.one(access, source.id(), false)).thenReturn(Optional.of(source));
        when(selection.mentions(access, source, Set.of("group/app#17", "group/api#6", "group/app#88"), 0, 11))
                .thenReturn(List.of(target));
        var page = new ItemParts.Page(0, 10);
        var result = provider.query(access, new ItemParts.Follow(source.address(), "mentions", false, page));
        assertThat(result.items()).containsExactly(target.address());
        assertThat(result.sourcePlaces()).containsOnlyKeys(target.address());
        assertThat(result.sourcePlaces().get(target.address())).containsExactly("title", "body");
        assertThat(result.gap()).contains(ItemParts.Gap.INCOMPLETE);
        var stale =
                provider.query(access, new ItemParts.Follow(source.address().at("before"), "mentions", false, page));
        assertThat(stale.gap()).contains(ItemParts.Gap.UNAVAILABLE);
    }
}
