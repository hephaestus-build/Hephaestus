package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ExpiredCredentialException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartList;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ReadingContract;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes.Author;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes.Discussion;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes.Note;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Revision;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.security.StoredSystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.WebClientResponseException;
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
            List.of(),
            false,
            "base");
    private final Requests.Transport transport = mock();
    private final GitLabSelection selection = mock();
    private final GitLabRead read =
            new GitLabRead(mock(), mock(), selection, mock(), mock(), mock(), mock(), mock(), mock());

    @BeforeEach
    void select() {
        when(transport.principal()).thenReturn(new Requests.Principal(1, 2, 3, "gitlab", "", "42"));
        when(selection.current(OWNER, 4)).thenReturn(Optional.of(WORK));
    }

    private Optional<Integration.State> current(Optional<String> thread) {
        return read.current(new Requests.ConnectionClient(OWNER, transport, GitLabWorkRequests.READS), "4", thread);
    }

    @Test
    void reviewCitationsSurviveRestoringTheStoredKeyAndFailClosedOnReplacement() {
        var original = new byte[32];
        var replacement = new byte[32];
        replacement[0] = 1;
        var firstHost = reviewReader(original);
        var restored = reviewReader(original.clone());
        var replaced = reviewReader(replacement);
        var item = ItemParts.Address.item(WORK.kind(), WORK.id());
        var citation = item.part(PartType.REVIEW, firstHost.reviewKeys(WORK).apply("17"));
        var writer = new PersonIdentity(3, "17", null);
        var keys = restored.reviewKeys(WORK);
        var current = new PartList(List.of(approval(keys.apply("17"), writer)), Optional.empty()).digested(item);
        var opened = (ItemParts.Content) current.open(citation);
        var pinned = citation.at(opened.value().version());
        assertThat(current.open(pinned)).isEqualTo(opened);
        var changed = replaced.reviewKeys(WORK);
        var rotated = new PartList(
                        List.of(
                                approval(changed.apply("17"), writer),
                                approval(changed.apply("18"), new PersonIdentity(3, "18", null))),
                        Optional.empty())
                .digested(item);
        assertThat(rotated.open(citation)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        assertThat(rotated.open(pinned)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
    }

    private static ItemContent.Part approval(String key, PersonIdentity writer) {
        return new ItemContent.Part(PartType.REVIEW, key, "-", ItemContent.Format.TEXT, "")
                .fields(Map.of("state", "APPROVED"))
                .by(writer, null, Instant.EPOCH);
    }

    private static GitLabSelection reviewReader(byte[] key) {
        StoredSystemSecrets secrets = mock();
        when(secrets.find("gitlab-review-member")).thenReturn(Optional.of(key));
        return new GitLabSelection(mock(), mock(), mock(), mock(), secrets);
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
    void workThatTheProviderNoLongerShowsIsGoneAndAnyOtherFailureIsNot() {
        when(transport.read(GitLabWorkRequests.REVISION, WORK.subject()))
                .thenThrow(answer(HttpStatus.NOT_FOUND), answer(HttpStatus.GONE), answer(HttpStatus.BAD_GATEWAY))
                .thenReturn(revision(44, false));
        assertThat(current(Optional.empty())).isEmpty();
        assertThat(current(Optional.empty())).isEmpty();
        assertThatThrownBy(() -> current(Optional.empty())).isInstanceOf(WebClientResponseException.BadGateway.class);
        when(transport.read(GitLabNotes.DISCUSSIONS, WORK.subject())).thenThrow(answer(HttpStatus.NOT_FOUND));
        assertThat(current(Optional.of("thread"))).isEmpty();
    }

    @Test
    void aCommentOnWorkThatGitLabDeletedEndsWithoutAFailure() {
        var note = JsonMapper.shared().readValue("""
                {"project":{"id":33},"merge_request":{"id":44,"iid":12,"target_project_id":33},
                 "object_attributes":{"id":9,"note":"Still true?","noteable_type":"MergeRequest","action":"create",
                  "system":false,"internal":false,"author_id":11,"noteable_id":44,"project_id":33}}
                """, GitLabNoteEventDTO.class);
        when(selection.parent(OWNER, 33, 44, ItemKind.GITLAB_MERGE_REQUEST, 9, 11))
                .thenReturn(Optional.of(WORK));
        when(transport.read(GitLabNotes.DISCUSSIONS, WORK.subject()))
                .thenThrow(answer(HttpStatus.NOT_FOUND), answer(HttpStatus.BAD_GATEWAY));
        var client = new Requests.ConnectionClient(OWNER, transport, Set.of(GitLabNotes.DISCUSSIONS));
        ConnectionClients clients = mock();
        when(clients.open(OWNER)).thenReturn(client);
        var deliveries = new GitLabDeliveries(selection, mock(), mock(), mock(), clients, mock());
        var event = new Event("gitlab", "note", 1L, Instant.EPOCH, "", null, 2L);
        EventSteps steps = mock();

        deliveries.note(event, note, steps);

        verifyNoInteractions(steps);
        assertThatThrownBy(() -> deliveries.note(event, note, steps))
                .isInstanceOf(WebClientResponseException.BadGateway.class);
    }

    private static WebClientResponseException answer(HttpStatus status) {
        return WebClientResponseException.create(
                status.value(), status.getReasonPhrase(), HttpHeaders.EMPTY, new byte[0], null);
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
        var provider = new GitLabRead(mock(), mock(), selection, mock(), mock(), discussions, mock(), mock(), mock());
        ItemReads.ItemAccess<GitLabScope> access = mock();
        var client = new Requests.ConnectionClient(OWNER, transport, GitLabWorkRequests.READS);
        when(clients.open(OWNER)).thenReturn(client);
        when(selection.one(access, WORK.id(), false)).thenReturn(Optional.of(WORK));
        when(selection.times(WORK)).thenReturn(Map.of());
        var description = ReadingContract.open(provider, access, WORK.address());
        assertThat(description.value().fields())
                .containsOnlyKeys("title", "state", "createdAt", "head", "base", "draft")
                .containsEntry("draft", "false");
        assertThat(description.value().parts()).isEmpty();
        assertThat(provider.open(access, WORK.address().at("before"))).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        when(transport.read(GitLabWorkRequests.REVISION, WORK.subject())).thenReturn(revision(44, false));
        var author = new Author(8, false);
        var reply = new Note(6, author, "It is in the description.", false, false, 44, Instant.EPOCH);
        var hidden = new Note(7, author, "Private", true, false, 44, Instant.EPOCH);
        when(transport.read(GitLabNotes.DISCUSSIONS, WORK.subject()))
                .thenReturn(
                        List.of(new Discussion("thread", List.of(reply)), new Discussion("internal", List.of(hidden))));
        var root = ItemParts.Address.item(WORK.kind(), WORK.id()).parts(PartType.COMMENT);
        var references = new CapturedReferences();
        var whole = references.during(() -> ReadingContract.open(provider, access, root));
        assertThat(references.entries())
                .containsExactlyInAnyOrder(new DiscussionEntries.Entry(DiscussionEntries.Kind.ISSUE_COMMENT, 6));
        assertThat(whole.value().parts()).singleElement().satisfies(comment -> {
            assertThat(comment.ref()).isEqualTo(ItemContent.PartRef.of(PartType.COMMENT, "note:6"));
            assertThat(comment.fields()).containsEntry(PartList.THREAD, "thread");
            assertThat(Objects.requireNonNull(comment.by()).time()).isEqualTo(Instant.EPOCH);
        });
        assertThat(whole.gap()).isEmpty();
        assertThat(provider.messages(access, root).orElseThrow().messages())
                .singleElement()
                .satisfies(said -> {
                    assertThat(said.thread()).isEqualTo("thread");
                    assertThat(said.id()).isEqualTo("note:6");
                    assertThat(said.text()).isEqualTo(reply.body());
                });
        var matches = provider.query(access, new ItemParts.Search(root, "description", new ItemParts.Page(0, 10)));
        assertThat(matches.completeAt()).contains(whole.value().version());
        assertThat(matches.items()).hasSize(1);
        assertThat(matches.items().getFirst().location()).isPresent();
        var member = matches.items().getFirst().whole();
        assertThat(member.partKey()).contains("note:6");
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
        var content = ReadingContract.open(provider, access, member);
        assertThat(content.writers()).containsExactly(new PersonIdentity(3, "8", null));
        assertThat(content.value().parts()).isEqualTo(whole.value().parts());
        assertThat(content.value().parts().getFirst().content()).isEqualTo(reply.body());
        when(transport.read(GitLabNotes.DISCUSSIONS, WORK.subject()))
                .thenReturn(List.of(new Discussion("thread", List.of(reply)), new Discussion("missing", List.of())));
        var partial = ReadingContract.open(provider, access, root);
        assertThat(partial.gap()).contains(ItemParts.Gap.INCOMPLETE);
        assertThat(partial.value().parts()).isEqualTo(whole.value().parts());
        // GitLab names the author and no time, and the mirror has no row yet.
        when(selection.times(WORK)).thenReturn(Map.of());
        when(transport.read(GitLabNotes.DISCUSSIONS, WORK.subject()))
                .thenReturn(List.of(new Discussion("thread", List.of(undated))));
        var early = ReadingContract.open(provider, access, root);
        assertThat(early.authorsOf(ItemContent.PartRef.of(PartType.COMMENT, "note:6")))
                .containsExactly(new PersonIdentity(3, "8", null));
        assertThat(provider.messages(access, root).orElseThrow().complete()).isEmpty();
        when(transport.read(GitLabNotes.DISCUSSIONS, WORK.subject()))
                .thenReturn(List.of(new Discussion("thread", List.of(reply))));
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

    /** The answer is in the form that GitLab gives, so the names of its fields are proved too. */
    @Test
    void aCommentOnTheChangeIsAboutItsLineAndACommentOnTheMergeRequestIsAboutNothing() {
        var answer = """
                [{"id": "thread", "notes": [
                  {"id": 1, "author": {"id": 8}, "body": "On the merge request.", "noteable_id": 44, "system": false, "internal": false},
                  {"id": 2, "author": {"id": 8}, "body": "On a new line.", "noteable_id": 44, "system": false, "internal": false,
                   "position": {"base_sha": "base", "start_sha": "base", "head_sha": "head", "position_type": "text",
                     "old_path": "Old.java", "new_path": "New.java", "old_line": null, "new_line": 9,
                     "line_range": {"start": {"type": "new", "old_line": null, "new_line": 7},
                                    "end": {"type": "new", "old_line": null, "new_line": 9}}}},
                  {"id": 3, "author": {"id": 8}, "body": "On a removed line.", "noteable_id": 44, "system": false, "internal": false,
                   "position": {"base_sha": "base", "start_sha": "base", "head_sha": "head", "position_type": "text",
                     "old_path": "Old.java", "new_path": "New.java", "old_line": 4, "new_line": null}},
                  {"id": 4, "author": {"id": 8}, "body": "On a picture.", "noteable_id": 44, "system": false, "internal": false,
                   "position": {"head_sha": "head", "position_type": "image",
                     "old_path": "a.png", "new_path": "a.png", "x": 1, "y": 2}}]}]
                """;
        var clients = mock(ConnectionClients.class);
        var discussions = new GitLabDiscussionReads(clients, mock(Removals.class), selection);
        var provider = new GitLabRead(mock(), mock(), selection, mock(), mock(), discussions, mock(), mock(), mock());
        ItemReads.ItemAccess<GitLabScope> access = mock();
        var client = new Requests.ConnectionClient(OWNER, transport, GitLabWorkRequests.READS);
        when(clients.open(OWNER)).thenReturn(client);
        when(selection.one(access, WORK.id(), false)).thenReturn(Optional.of(WORK));
        when(selection.times(WORK)).thenReturn(Map.of());
        when(transport.read(GitLabWorkRequests.REVISION, WORK.subject())).thenReturn(revision(44, false));
        when(transport.read(GitLabNotes.DISCUSSIONS, WORK.subject()))
                .thenReturn(List.of(JsonMapper.builder().build().readValue(answer, Discussion[].class)));

        var root = ItemParts.Address.item(WORK.kind(), WORK.id()).parts(PartType.COMMENT);
        var parts = ((ItemParts.Content) provider.open(access, root)).value().parts();
        var renamed = ItemContent.PartRef.of(PartType.CHANGED_FILE, "New.java");
        var picture = ItemContent.PartRef.of(PartType.CHANGED_FILE, "a.png");
        var head = Optional.of("head");
        assertThat(parts)
                .extracting(ItemContent.Part::about)
                .containsExactly(
                        null,
                        new ItemContent.About(renamed, Optional.of(Location.lines(Location.Side.NEW, 7, 9)), head),
                        new ItemContent.About(renamed, Optional.of(Location.lines(Location.Side.OLD, 4, 4)), head),
                        new ItemContent.About(picture, Optional.empty(), head));
    }

    @Test
    void aThreadHasItsStateAndItsPlaceAndOutlivesItsFirstNote() {
        var answer = """
                [{"id": "talk", "notes": [
                  {"id": 1, "author": {"id": 8}, "body": "On the merge request.", "noteable_id": 44, "system": false, "internal": false,
                   "created_at": "2026-01-01T00:00:00Z", "resolvable": false}]},
                 {"id": "line", "notes": [
                  {"id": 2, "author": {"id": 8}, "body": "On a line.", "noteable_id": 44, "system": false, "internal": false,
                   "created_at": "2026-01-02T00:00:00Z", "resolvable": true, "resolved": true,
                   "position": {"head_sha": "head", "old_path": "A.java", "new_path": "A.java",
                     "old_line": null, "new_line": 9}},
                  {"id": 3, "author": {"id": 9}, "body": "Done.", "noteable_id": 44, "system": false, "internal": false,
                   "created_at": "2026-01-03T00:00:00Z", "resolvable": true, "resolved": true}]}]
                """;
        var clients = mock(ConnectionClients.class);
        var removals = mock(Removals.class);
        var discussions = new GitLabDiscussionReads(clients, removals, selection);
        var provider = new GitLabRead(mock(), mock(), selection, mock(), mock(), discussions, mock(), mock(), mock());
        ItemReads.ItemAccess<GitLabScope> access = mock();
        var client = new Requests.ConnectionClient(OWNER, transport, GitLabWorkRequests.READS);
        when(clients.open(OWNER)).thenReturn(client);
        when(selection.one(access, WORK.id(), false)).thenReturn(Optional.of(WORK));
        var resolved = Instant.parse("2026-02-01T00:00:00Z");
        var times = new GitLabSelection.Times(Instant.EPOCH, resolved, true);
        when(selection.times(WORK)).thenReturn(Map.of("note:2", times, "note:3", times));
        when(transport.read(GitLabWorkRequests.REVISION, WORK.subject())).thenReturn(revision(44, false));
        when(transport.read(GitLabNotes.DISCUSSIONS, WORK.subject()))
                .thenReturn(List.of(JsonMapper.builder().build().readValue(answer, Discussion[].class)));

        var item = ItemParts.Address.item(WORK.kind(), WORK.id());
        var threads = ReadingContract.open(provider, access, item.parts(PartType.THREAD));
        assertThat(threads.gap()).isEmpty();
        assertThat(threads.value().parts())
                .as("GitLab gives a state only to a thread that can be resolved")
                .extracting(ItemContent.Part::partKey, ItemContent.Part::fields)
                .containsExactly(
                        tuple("talk", Map.of()),
                        tuple("line", Map.of("resolved", "true", "resolvedAt", resolved.toString())));
        var line = threads.value().parts().getLast();
        assertThat(line.about())
                .isEqualTo(new ItemContent.About(
                        ItemContent.PartRef.of(PartType.CHANGED_FILE, "A.java"),
                        Optional.of(Location.lines(Location.Side.NEW, 9, 9)),
                        Optional.of("head")));
        assertThat(ReadingContract.open(provider, access, item.parts(PartType.COMMENT))
                        .value()
                        .parts())
                .allSatisfy(note -> assertThat(note.fields()).doesNotContainKey("resolvedAt"))
                .extracting(ItemContent.Part::partKey, ItemContent.Part::parent)
                .containsExactly(
                        tuple("note:1", ItemContent.PartRef.of(PartType.THREAD, "talk")),
                        tuple("note:2", ItemContent.PartRef.of(PartType.THREAD, "line")),
                        tuple("note:3", ItemContent.PartRef.of(PartType.THREAD, "line")));

        when(removals.isRemoved(3, "8", null)).thenReturn(true);
        assertThat(ReadingContract.open(provider, access, item.parts(PartType.THREAD))
                        .value()
                        .parts())
                .as("the thread stays with the writer of the first note that is left")
                .singleElement()
                .satisfies(left -> {
                    assertThat(left.partKey()).isEqualTo("line");
                    assertThat(Objects.requireNonNull(left.by()).writer()).isEqualTo(new PersonIdentity(3, "9", null));
                    assertThat(left.about()).isNull();
                });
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

    @Test
    void aProjectIsItsFieldsAndItsVersionFollowsThem() {
        ItemReads.ItemAccess<GitLabScope> access = mock();
        var place = ItemParts.Address.item(ItemKind.GITLAB_PROJECT, "9");
        assertThat(read.open(access, place)).as("a reader of none of its work").isEqualTo(ItemParts.Gap.REFUSED);
        assertThat(read.visibility(access, place)).isEmpty();

        when(selection.root(access, "9")).thenReturn(Optional.of(new GitLabSelection.Root("9", 5, "group/app")));
        var allowed = Set.of(Feature.CHANGES);
        when(access.parameters())
                .thenReturn(new GitLabScope(
                        1, 2, false, Map.of(new Source(2, 5), allowed), URI.create("https://work.example"), false));
        when(selection.repositoryFacts(access, 9, allowed)).thenReturn(Map.of("severalChangeAuthors", "true"));
        var first = ReadingContract.open(read, access, place);
        assertThat(first.value().fields())
                .containsExactlyInAnyOrderEntriesOf(Map.of("name", "group/app", "severalChangeAuthors", "true"));
        assertThat(first.writers()).isEmpty();
        assertThat(read.visibility(access, place)).contains("gitlab:5:repository");
        var known = place.at(first.value().version());
        assertThat(read.open(access, known)).isEqualTo(first);

        when(selection.repositoryFacts(access, 9, allowed)).thenReturn(Map.of());
        assertThat(read.open(access, known)).as("a fact changed").isEqualTo(ItemParts.Gap.UNAVAILABLE);
        assertThat(read.open(access, place.parts(PartType.FILE)))
                .as("a project has no part")
                .isEqualTo(ItemParts.Gap.REFUSED);
        assertThat(read.visibility(access, place.parts(PartType.FILE))).isEmpty();
        var found =
                read.find(List.of(access), new ItemParts.Find(ItemKind.GITLAB_PROJECT, "", new ItemParts.Page(0, 10)));
        assertThat(found.gap()).contains(ItemParts.Gap.UNSUPPORTED);
    }
}
