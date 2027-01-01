package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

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
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabNotes;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabNotes.Author;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabNotes.Discussion;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabNotes.Note;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests.Revision;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class GitLabReadTest extends BaseUnitTest {
    private static final Requests.Receiver OWNER = new Requests.Receiver(1, 2);
    private static final GitLabSelection.Work WORK = new GitLabSelection.Work(
            OWNER,
            "4",
            "gitlab.merge_request",
            44,
            33,
            "org/repo",
            12,
            88,
            77,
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
    private final Requests.Transport transport = mock();
    private final GitLabSelection selection = mock();
    private final GitLabRead read = new GitLabRead(mock(), mock(), selection, mock(), mock(), mock(), mock());

    @BeforeEach
    void select() {
        when(transport.principal()).thenReturn(new Requests.Principal(1, 2, 3, "gitlab", "", "42"));
        when(selection.current(OWNER, 4)).thenReturn(Optional.of(WORK));
    }

    private Optional<Integration.State> current(Optional<String> thread) {
        var integration = new GitLabIntegration()
                .gitLabWork(read, selection, new GitLabObservations(), new GitLabActions(selection));
        return integration.current(
                new Requests.ConnectionClient(
                        OWNER, transport, integration.connect().reads()),
                "4",
                thread);
    }

    @Test
    void readsMergeRequestsWithoutIssueFlagsAndRequiresIssueVisibility() {
        var mapper = JsonMapper.builder().build();
        var merge = mapper.readValue("""
                {"id":44,"project_id":33,"iid":12,"discussion_locked":null,"sha":"head","draft":false}
                """, Revision.class);
        assertThat(merge.matches(WORK.subject(), 44)).isTrue();
        assertThat(merge.locked()).isFalse();
        var issue = new GitLabWorkRequests.Subject(33, 12, false);
        assertThat(merge.matches(issue, 44)).isFalse();
        var visible = mapper.readValue("""
                {"id":44,"project_id":33,"iid":12,"confidential":false}
                """, Revision.class);
        assertThat(visible.matches(issue, 44)).isTrue();
        var diff = mapper.readValue("""
                {"old_path":"file","new_path":"file","diff":"+new"}
                """, GitLabWorkRequests.Diff.class);
        assertThat(diff.collapsed()).isFalse();
        assertThat(diff.tooLarge()).isFalse();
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
        var original = new Note(6, author, "Check the test", false, false, 44, Instant.EPOCH);
        var edit = new Note(6, author, "Fixed", false, false, 44, Instant.EPOCH);
        var hidden = new Note(7, author, "Private", true, false, 44, Instant.EPOCH);
        when(transport.read(GitLabNotes.DISCUSSIONS, WORK.subject()))
                .thenReturn(List.of(new Discussion("thread", List.of(original))))
                .thenReturn(List.of(new Discussion("thread", List.of(edit))))
                .thenReturn(List.of(new Discussion("thread", List.of(edit, hidden))));
        var first = current(Optional.of("thread")).orElseThrow();
        assertThat(current(Optional.of("thread")).orElseThrow().lastMessage()).isNotEqualTo(first.lastMessage());
        assertThat(current(Optional.of("thread"))).isEmpty();
    }

    @Test
    void opensTheSelectedReplyButNeitherAnInternalNoteNorAnErasedAuthor() {
        var clients = mock(ConnectionClients.class);
        var removals = mock(Removals.class);
        var discussions = new GitLabDiscussionReads(clients, removals, selection);
        var provider = new GitLabRead(mock(), mock(), selection, mock(), mock(), discussions, mock());
        assertThat(provider.sharedPart(WORK.kind())).contains("change");
        ItemReads.ItemAccess<GitLabSelection.Scope> access = mock();
        var client = new Requests.ConnectionClient(OWNER, transport, new GitLabIntegration().reads());
        when(clients.open(OWNER)).thenReturn(client);
        when(selection.one(access, WORK.id(), false)).thenReturn(Optional.of(WORK));
        when(selection.times(WORK)).thenReturn(Map.of());
        var description = (ItemParts.Content) provider.open(access, WORK.address());
        assertThat(description.value().parts())
                .extracting(part -> part.place())
                .containsExactly("title", "body", "state", "createdAt");
        assertThat(provider.open(access, WORK.address().at("before"))).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        when(transport.read(GitLabWorkRequests.REVISION, WORK.subject())).thenReturn(revision(44, false));
        var author = new Author(8, false);
        var reply = new Note(6, author, "It is in the description.", false, false, 44, Instant.EPOCH);
        var hidden = new Note(7, author, "Private", true, false, 44, Instant.EPOCH);
        when(transport.read(GitLabNotes.DISCUSSIONS, WORK.subject()))
                .thenReturn(
                        List.of(new Discussion("thread", List.of(reply)), new Discussion("internal", List.of(hidden))));
        var root = new ItemParts.Address(WORK.kind(), WORK.id(), "discussion", Optional.empty(), Optional.empty());
        var whole = (ItemParts.Content) provider.open(access, root);
        assertThat(whole.value().parts())
                .extracting(part -> part.place())
                .containsExactly("note:6:thread", "note:6:author", "note:6:createdAt", "note:6:body");
        assertThat(whole.value().parts()).allMatch(field -> field.byline() != null);
        assertThat(whole.gap()).isEmpty();
        var matches = provider.query(access, new ItemParts.Search(root, "description", new ItemParts.Page(0, 10)));
        assertThat(matches.completeAt()).contains(whole.value().version());
        assertThat(matches.items()).hasSize(1);
        var member = matches.items().getFirst();
        assertThat(member.member()).contains("note:6");
        var thread = new Discussion("thread", List.of(reply));
        when(selection.times(WORK))
                .thenReturn(Map.of("note:6", new GitLabSelection.Times(Instant.EPOCH.plusSeconds(1), null)));
        assertThat(discussions.pin(WORK, 3, thread, reply)).contains(member);
        var undated = new Note(6, author, reply.body(), false, false, 44, null);
        when(selection.times(WORK)).thenReturn(Map.of("note:6", new GitLabSelection.Times(Instant.EPOCH, null)));
        assertThat(discussions.pin(WORK, 3, new Discussion("thread", List.of(undated)), undated))
                .contains(member);
        assertThat(discussions.pin(WORK, 3, new Discussion("thread", List.of(reply, hidden)), reply))
                .isEmpty();
        var changed = new Note(6, author, "Edited.", false, false, 44, Instant.EPOCH);
        assertThat(discussions
                        .pin(WORK, 3, new Discussion("thread", List.of(changed)), changed)
                        .orElseThrow()
                        .version())
                .isNotEqualTo(member.version());
        var content = (ItemParts.Content) provider.open(access, member);
        assertThat(content.writers()).containsExactly(new PersonIdentity(3, "8", null));
        assertThat(content.value().parts())
                .extracting(part -> part.place())
                .containsExactly("thread", "author", "createdAt", "body");
        assertThat(content.value().parts().getLast().content()).isEqualTo(reply.body());
        when(transport.read(GitLabNotes.DISCUSSIONS, WORK.subject()))
                .thenReturn(List.of(new Discussion("thread", List.of(reply)), new Discussion("missing", List.of())));
        var partial = (ItemParts.Content) provider.open(access, root);
        assertThat(partial.gap()).contains(ItemParts.Gap.INCOMPLETE);
        assertThat(partial.value().parts()).isEqualTo(whole.value().parts());
        when(removals.isRemoved(3, "8", null)).thenReturn(true);
        assertThat(discussions.pin(WORK, 3, thread, reply)).isEmpty();
        assertThat(provider.open(access, member)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
    }

    @Test
    void followsTheRightNamespaceAndDistinguishesMergeRequestsFromIssues() {
        var provider = read;
        ItemReads.ItemAccess<GitLabSelection.Scope> access = mock();
        var source = new GitLabSelection.Work(
                OWNER,
                "5",
                "gitlab.work_item",
                45,
                33,
                "org/repo",
                13,
                89,
                77,
                "now",
                "now",
                "Fix !12",
                "Related group/sub/project#12 and #12",
                Set.of(),
                "OPENED",
                Instant.EPOCH,
                null,
                null,
                null,
                null);
        var target = WORK;
        when(selection.one(access, source.id(), false)).thenReturn(Optional.of(source));
        when(selection.mentions(access, source, Set.of("org/repo!12", "group/sub/project#12", "org/repo#12"), 0, 11))
                .thenReturn(List.of(target));
        var page = new ItemParts.Page(0, 10);
        var result = provider.query(access, new ItemParts.Follow(source.address(), "mentions", false, page));
        assertThat(result.items()).containsExactly(target.address());
        assertThat(result.sourcePlaces()).containsOnlyKeys(target.address());
        assertThat(result.sourcePlaces().get(target.address())).containsExactly("title");
        assertThat(result.gap()).contains(ItemParts.Gap.INCOMPLETE);
        var stale =
                provider.query(access, new ItemParts.Follow(source.address().at("before"), "mentions", false, page));
        assertThat(stale.gap()).contains(ItemParts.Gap.UNAVAILABLE);
    }
}
