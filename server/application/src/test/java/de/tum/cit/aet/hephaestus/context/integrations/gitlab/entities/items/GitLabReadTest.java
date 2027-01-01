package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ExpiredCredentialException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemMembers;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes.Author;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes.Discussion;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes.Note;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Revision;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.security.StoredSystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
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
    private final GitLabRead read =
            new GitLabRead(mock(), mock(), selection, mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock());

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
    void reviewCitationsSurviveRestoringTheStoredKeyAndFailClosedOnReplacement() {
        var original = new byte[32];
        var replacement = new byte[32];
        replacement[0] = 1;
        var firstHost = reviewReader(original);
        var restored = reviewReader(original.clone());
        var replaced = reviewReader(replacement);
        var citation = new ItemParts.Address(
                WORK.kind(),
                WORK.id(),
                "reviews",
                Optional.of(firstHost.reviewKeys(WORK).apply("17")),
                Optional.empty());
        var approval = new ItemContent.Part("state", ItemContent.Kind.TEXT, "APPROVED", List.of());
        var writer = new PersonIdentity(3, "17", null);
        var keys = restored.reviewKeys(WORK);
        var current = new ItemMembers(
                List.of(new ItemMembers.Member(keys.apply("17"), List.of(approval), Set.of(writer))), Optional.empty());
        var opened = (ItemParts.Content) current.open(citation);
        var pinned = citation.at(opened.value().version());
        assertThat(current.open(pinned)).isEqualTo(opened);
        var changed = replaced.reviewKeys(WORK);
        var rotated = new ItemMembers(
                List.of(
                        new ItemMembers.Member(changed.apply("17"), List.of(approval), Set.of(writer)),
                        new ItemMembers.Member(
                                changed.apply("18"), List.of(approval), Set.of(new PersonIdentity(3, "18", null)))),
                Optional.empty());
        assertThat(rotated.open(citation)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        assertThat(rotated.open(pinned)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
    }

    private static GitLabSelection reviewReader(byte[] key) {
        StoredSystemSecrets secrets = mock();
        when(secrets.find("gitlab-review-member")).thenReturn(Optional.of(key));
        return new GitLabSelection(mock(), mock(), mock(), secrets);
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

    private static Revision revision(long id, String head) {
        return new Revision(id, 33, 12, "opened", head, false, false, false, Instant.EPOCH, "1", null);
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
        assertThat(current(Optional.empty()).orElseThrow().version().value()).isEqualTo("head");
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
        var provider = new GitLabRead(
                mock(), mock(), selection, mock(), mock(), discussions, mock(), mock(), mock(), mock(), mock());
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
        var references = new CapturedReferences();
        var whole = (ItemParts.Content) references.during(() -> provider.open(access, root));
        assertThat(references.entries())
                .containsExactlyInAnyOrder(new DiscussionEntries.Entry(DiscussionEntries.Kind.ISSUE_COMMENT, 6));
        assertThat(whole.value().parts())
                .extracting(part -> part.place())
                .containsExactly("note:6:thread", "note:6:createdAt", "note:6:body");
        assertThat(whole.value().parts()).allMatch(field -> field.byline() != null);
        assertThat(whole.gap()).isEmpty();
        assertThat(provider.discussion(access, root).orElseThrow().messages())
                .singleElement()
                .satisfies(said -> {
                    assertThat(said.thread()).isEqualTo("thread");
                    assertThat(said.id()).isEqualTo("note:6");
                    assertThat(said.text()).isEqualTo(reply.body());
                });
        var matches = provider.query(access, new ItemParts.Search(root, "description", new ItemParts.Page(0, 10)));
        assertThat(matches.completeAt()).contains(whole.value().version());
        assertThat(matches.items()).hasSize(1);
        var member = matches.items().getFirst();
        assertThat(member.member()).contains("note:6");
        var thread = new Discussion("thread", List.of(reply));
        when(selection.times(WORK))
                .thenReturn(Map.of("note:6", new GitLabSelection.Times(Instant.EPOCH.plusSeconds(1), null, false)));
        assertThat(discussions.pin(WORK, 3, thread, reply)).contains(member);
        var undated = new Note(6, author, reply.body(), false, false, 44, null);
        when(selection.times(WORK)).thenReturn(Map.of("note:6", new GitLabSelection.Times(Instant.EPOCH, null, false)));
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
                .containsExactly("thread", "createdAt", "body");
        assertThat(content.value().parts().getLast().content()).isEqualTo(reply.body());
        when(transport.read(GitLabNotes.DISCUSSIONS, WORK.subject()))
                .thenReturn(List.of(new Discussion("thread", List.of(reply)), new Discussion("missing", List.of())));
        var partial = (ItemParts.Content) provider.open(access, root);
        assertThat(partial.gap()).contains(ItemParts.Gap.INCOMPLETE);
        assertThat(partial.value().parts()).isEqualTo(whole.value().parts());
        // Another note arrives during the read. The first one is still there.
        when(transport.read(GitLabWorkRequests.REVISION, WORK.subject()))
                .thenReturn(revision(44, "head"), revision(44, "next"), revision(44, "next"));
        assertThat(provider.open(access, member)).isInstanceOf(ItemParts.Content.class);
        var heads = new AtomicInteger();
        when(transport.read(GitLabWorkRequests.REVISION, WORK.subject()))
                .thenAnswer(_ -> revision(44, "head" + heads.incrementAndGet()));
        assertThatThrownBy(() -> provider.open(access, member)).isInstanceOf(ItemParts.AwayException.class);
        when(transport.read(GitLabWorkRequests.REVISION, WORK.subject())).thenReturn(revision(44, false));
        when(removals.isRemoved(3, "8", null)).thenReturn(true);
        assertThat(discussions.pin(WORK, 3, thread, reply)).isEmpty();
        assertThat(provider.open(access, member)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        // An erased author and a limit of GitLab are two answers. Only the second one can change.
        when(transport.read(GitLabNotes.DISCUSSIONS, WORK.subject()))
                .thenThrow(new ProviderReply.ThrottleException(Instant.EPOCH), new ExpiredCredentialException());
        assertThatThrownBy(() -> provider.open(access, member)).isInstanceOf(ItemParts.AwayException.class);
        assertThatThrownBy(() -> provider.open(access, member)).isInstanceOf(ItemParts.AwayException.class);
    }

    @Test
    void extractsLocalAndQualifiedReferencesBeforeTheTargetArrives() {
        var origin = URI.create("https://work.example");
        var source = origin.resolve("/org/repo/-/issues/13");
        assertThat(read.references(origin, source, "Fix !12, related group/sub/project#12 and #12"))
                .extracting(uri -> read.destination(origin, uri).orElseThrow().key())
                .containsExactly("org/repo!12", "group/sub/project#12", "org/repo#12");
        assertThat(read.destination(origin, origin.resolve("/unrelated"))).isEmpty();
    }
}
