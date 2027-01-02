package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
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
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Author;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Message;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.ReviewThread;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubWorkRequests.Ref;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubWorkRequests.Revision;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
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

class GitHubReadTest extends BaseUnitTest {
    private static final Conversation PULL = new Conversation("example/project", 7, true, Optional.empty());
    private static final Requests.Receiver OWNER = new Requests.Receiver(1, 2);
    private final Requests.Transport transport = mock();
    private final GitHubSubjects subjects = mock();
    private final GitHubRead read = new GitHubRead(
            mock(), mock(), mock(), subjects, mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock());

    @BeforeEach
    void select() {
        when(transport.principal()).thenReturn(new Requests.Principal(1, 2, 3, "github", "", "42"));
        when(subjects.find(1, 2, 44))
                .thenReturn(Optional.of(new GitHubSubjects.Subject(
                        44, "node", PULL.repository(), PULL.number(), new ItemKind(ItemKind.GITHUB_PULL_REQUEST))));
    }

    @Test
    void checksKeepSameNamedProducersSeparateAndDropTheOldHeadOnAPush() {
        var pull = new PullRequest();
        String head = "b".repeat(40);
        pull.setHeadRefOid(head);
        var item = ItemParts.Address.item(ItemKind.GITHUB_PULL_REQUEST, "44");
        var root = item.parts(PartType.CI_JOB);
        var first = check("run1", 1L, "success");
        var second = check("run2", 2L, "failure");
        var observed = new HeadCheckRuns(head, List.of(first, second), false, Instant.EPOCH, null);
        // A job has no version from GitHub, so the reader gives each one a digest of what it shows.
        var runs = GitHubSelection.checks(pull, observed).digested(item);
        var hits = runs.search(new ItemParts.Search(root, "Build", new ItemParts.Page(0, 10)));
        assertThat(hits.items())
                .extracting(address -> address.partKey().orElseThrow())
                .containsExactly("CI/Build", "CI/Build #2");
        assertThat(hits.gap()).contains(ItemParts.Gap.INCOMPLETE);
        var failure = hits.items().getLast().whole();
        var report = (ItemParts.Content) runs.open(failure);
        assertThat(report.value().parts()).singleElement().satisfies(job -> {
            assertThat(job.content()).isEqualTo("Build: failure");
            assertThat(job.fields())
                    .containsEntry("conclusion", "failure")
                    .containsEntry("appId", "2")
                    .containsEntry("commit", head);
        });

        var retry = check("run3", 2L, "success");
        var later = new HeadCheckRuns(head, List.of(first, retry), true, Instant.EPOCH, null);
        pull.setHeadCheckSha(head);
        pull.setHeadCheckState(CheckState.SUCCESS);
        var passing = GitHubSelection.checks(pull, later).digested(item);
        assertThat(passing.open(failure))
                .as("a rerun is the same job in another version")
                .isEqualTo(ItemParts.Gap.UNAVAILABLE);
        assertThat(passing.open(failure.now()))
                .isInstanceOfSatisfying(
                        ItemParts.Content.class,
                        rerun -> assertThat(rerun.value().parts().getFirst().fields())
                                .containsEntry("conclusion", "success"));
        var passed = (ItemParts.Content) passing.open(root);
        assertThat(passed.gap()).isEmpty();
        assertThat(passed.value().fields()).containsEntry("state", "SUCCESS");
        pull.setHeadRefOid("c".repeat(40));
        var changed = GitHubSelection.checks(pull, later).digested(item);
        assertThat(changed.open(root.at(passed.value().version()))).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        var pending = (ItemParts.Content) changed.open(root);
        assertThat(pending.gap()).contains(ItemParts.Gap.INCOMPLETE);
        assertThat(pending.value().fields()).doesNotContainKey("state");
        assertThat(pending.value().parts()).isEmpty();
    }

    private static HeadCheckRuns.Run check(String id, long app, String conclusion) {
        return new HeadCheckRuns.Run(
                "Build",
                "CI",
                conclusion,
                true,
                null,
                null,
                Instant.EPOCH,
                new HeadCheckRuns.Occurrence(HeadCheckRuns.Kind.CHECK_RUN, id, app, "completed", conclusion));
    }

    private Optional<Integration.State> current(Optional<String> thread) {
        return read.current(new Requests.ConnectionClient(OWNER, transport, GitHubWorkRequests.READS), "44", thread);
    }

    private static Revision revision(String node, String head) {
        return new Revision(node, "open", Instant.EPOCH, new Ref(head), false, false, false);
    }

    @Test
    void aReusedNumberCannotRedirectAPendingAction() {
        when(transport.read(GitHubWorkRequests.REVISION, PULL)).thenReturn(revision("other", "same-head"));
        assertThat(current(Optional.empty())).isEmpty();
    }

    @Test
    void workThatTheProviderNoLongerShowsIsGoneAndAnyOtherFailureIsNot() {
        when(transport.read(GitHubWorkRequests.REVISION, PULL))
                .thenThrow(answer(HttpStatus.NOT_FOUND), answer(HttpStatus.GONE), answer(HttpStatus.BAD_GATEWAY))
                .thenReturn(revision("node", "head"));
        assertThat(current(Optional.empty())).isEmpty();
        assertThat(current(Optional.empty())).isEmpty();
        assertThatThrownBy(() -> current(Optional.empty())).isInstanceOf(WebClientResponseException.BadGateway.class);
        when(transport.read(GitHubRequests.MESSAGES, PULL)).thenThrow(answer(HttpStatus.NOT_FOUND));
        assertThat(current(Optional.of("5"))).isEmpty();
    }

    private static WebClientResponseException answer(HttpStatus status) {
        return WebClientResponseException.create(
                status.value(), status.getReasonPhrase(), HttpHeaders.EMPTY, new byte[0], null);
    }

    @Test
    void followsTheHeadOfTheSelectedNode() {
        when(transport.read(GitHubWorkRequests.REVISION, PULL))
                .thenReturn(revision("node", "old"), revision("node", "new"));
        assertThat(current(Optional.empty()).orElseThrow().version().value()).isEqualTo("old");
        assertThat(current(Optional.empty()).orElseThrow().version().value()).isEqualTo("new");
    }

    @Test
    void anEditChangesTheGuardEvenWhenTheCommentIdAndHeadStayTheSame() {
        when(transport.read(GitHubWorkRequests.REVISION, PULL)).thenReturn(revision("node", "same"));
        var root = new Message(5, new Author(42), "Check the test", null, null, Instant.EPOCH, null);
        var reply = new Message(6, new Author(7), "Why?", null, 5L, Instant.EPOCH, null);
        var edit = new Message(6, new Author(7), "Fixed", null, 5L, Instant.EPOCH, null);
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
        ItemReads.ItemAccess<GitHubScope> access = mock();
        var provider = new GitHubRead(
                mock(),
                mock(),
                selection,
                subjects,
                mock(),
                new GitHubDiscussion(clients, removals, selection),
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
                mock());
        assertThat(Objects.requireNonNull(provider.kinds().get(ItemKind.GITHUB_PULL_REQUEST))
                        .ownVersion(PartType.COMMENT))
                .isTrue();
        var client = new Requests.ConnectionClient(OWNER, transport, GitHubWorkRequests.READS);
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
                List.of(),
                true,
                "base");
        when(selection.one(access, "44", true)).thenReturn(Optional.of(work));
        when(selection.one(access, "44", false)).thenReturn(Optional.of(work));
        when(selection.times(work)).thenReturn(Map.of("review:6", new GitHubSelection.Times(Instant.EPOCH, null)));
        var description = ReadingContract.open(provider, access, work.address());
        assertThat(description.value().fields())
                .containsOnlyKeys("title", "state", "createdAt", "head", "base", "draft")
                .containsEntry("draft", "true");
        assertThat(description.value().parts()).isEmpty();
        assertThat(provider.open(access, work.address().at("before"))).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        when(transport.read(GitHubWorkRequests.REVISION, PULL)).thenReturn(revision("node", "head"));
        var issue = new Conversation(PULL.repository(), PULL.number(), false, Optional.empty());
        when(transport.read(GitHubRequests.MESSAGES, issue)).thenReturn(List.of());
        when(transport.read(GitHubRequests.MESSAGES, PULL)).thenReturn(List.of());
        var discussion = ItemParts.Address.item(work.kind(), work.id()).parts(PartType.COMMENT);
        var empty = ReadingContract.open(provider, access, discussion);
        assertThat(empty.gap()).isEmpty();
        assertThat(empty.value().parts()).isEmpty();
        var root = new Message(5, new Author(42), "Check the test", null, null, Instant.EPOCH, null);
        var reply = new Message(6, new Author(7), "The description explains the limit.", null, 5L, Instant.EPOCH, null);
        var edit = new Message(6, new Author(7), "Changed", null, 5L, Instant.EPOCH, null);
        when(transport.read(GitHubRequests.MESSAGES, PULL))
                .thenReturn(List.of(root, reply))
                .thenReturn(List.of(root, reply))
                .thenReturn(List.of(root, reply))
                .thenReturn(List.of(root, reply))
                .thenReturn(List.of(root, edit));
        var references = new CapturedReferences();
        var whole = references.during(() -> ReadingContract.open(provider, access, discussion));
        assertThat(references.entries())
                .containsExactlyInAnyOrder(
                        new DiscussionEntries.Entry(DiscussionEntries.Kind.INLINE_COMMENT, 5),
                        new DiscussionEntries.Entry(DiscussionEntries.Kind.INLINE_COMMENT, 6));
        assertThat(whole.gap()).isEmpty();
        assertThat(whole.value().parts()).allMatch(comment -> comment.by() != null);
        assertThat(whole.value().parts()).extracting(ItemContent.Part::partKey).containsExactly("review:5", "review:6");
        // The names are those of the events, or a question would not find itself.
        assertThat(provider.messages(access, discussion).orElseThrow().messages())
                .extracting(
                        ItemParts.Posted::thread, ItemParts.Posted::id, ItemParts.Posted::top, ItemParts.Posted::text)
                .containsExactlyInAnyOrder(
                        tuple("5", "review:5", false, root.body()), tuple("5", "review:6", false, reply.body()));
        var member = discussion.part(PartType.COMMENT, "review:6");
        var answer = ReadingContract.open(provider, access, member);
        assertThat(answer.value().parts()).singleElement().satisfies(comment -> {
            assertThat(comment.ref()).isEqualTo(ItemContent.PartRef.of(PartType.COMMENT, "review:6"));
            assertThat(comment.content()).isEqualTo(reply.body());
            assertThat(comment.fields()).containsEntry(PartList.THREAD, "review:5");
            assertThat(Objects.requireNonNull(comment.by()).time()).isEqualTo(Instant.EPOCH);
        });
        assertThat(answer.writers()).containsExactly(new PersonIdentity(3, "7", null));
        var pinned = member.at(answer.value().version());
        assertThat(provider.query(access, new ItemParts.Search(member, "limit", new ItemParts.Page(0, 10)))
                        .items())
                .singleElement()
                .satisfies(hit -> {
                    assertThat(hit.whole()).isEqualTo(pinned);
                    assertThat(hit.location()).isPresent();
                });
        assertThat(provider.open(access, pinned)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        when(transport.read(GitHubRequests.MESSAGES, issue))
                .thenReturn(List.of(new Message(9, new Author(42), null, null, null, null, null)));
        var partial = ReadingContract.open(provider, access, discussion);
        assertThat(partial.gap()).contains(ItemParts.Gap.INCOMPLETE);
        assertThat(partial.value().parts())
                .extracting(ItemContent.Part::partKey)
                .contains("review:5");
        // GitHub names the author and no time, and the mirror has no row yet.
        var early = new Message(12, new Author(7), "Too early", null, null, null, null);
        when(transport.read(GitHubRequests.MESSAGES, PULL)).thenReturn(List.of(early));
        assertThat(ReadingContract.open(provider, access, discussion)
                        .authorsOf(ItemContent.PartRef.of(PartType.COMMENT, "review:12")))
                .containsExactly(new PersonIdentity(3, "7", null));
        assertThat(provider.messages(access, discussion).orElseThrow().complete())
                .isEmpty();
        when(transport.read(GitHubRequests.MESSAGES, issue)).thenReturn(List.of());
        when(transport.read(GitHubRequests.MESSAGES, PULL)).thenReturn(List.of(root, reply));
        // Another comment arrives during the read. The first one is still there.
        when(transport.read(GitHubWorkRequests.REVISION, PULL))
                .thenReturn(revision("node", "head"), revision("node", "next"), revision("node", "next"));
        assertThat(provider.open(access, member)).isInstanceOf(ItemParts.Content.class);
        var heads = new AtomicInteger();
        when(transport.read(GitHubWorkRequests.REVISION, PULL))
                .thenAnswer(_ -> revision("node", "head" + heads.incrementAndGet()));
        assertThatThrownBy(() -> provider.open(access, member)).isInstanceOf(ItemParts.AwayException.class);
        assertThatThrownBy(() -> provider.messages(access, discussion)).isInstanceOf(ItemParts.AwayException.class);
        when(transport.read(GitHubWorkRequests.REVISION, PULL)).thenReturn(revision("node", "head"));
        // A limit of GitHub is no answer about the comments.
        var limit = Instant.parse("2026-04-04T12:00:00Z");
        when(transport.read(GitHubRequests.MESSAGES, PULL)).thenThrow(new ProviderReply.ThrottleException(limit));
        assertThatThrownBy(() -> provider.messages(access, discussion))
                .isInstanceOfSatisfying(
                        ItemParts.AwayException.class,
                        away -> assertThat(away.until()).isEqualTo(limit));
        assertThatThrownBy(() -> provider.open(access, member)).isInstanceOf(ItemParts.AwayException.class);
        doThrow(new SecurityException()).when(transport).read(GitHubRequests.MESSAGES, PULL);
        assertThat(provider.messages(access, discussion)).isEmpty();
        assertThat(provider.open(access, member)).isEqualTo(ItemParts.Gap.REFUSED);
        doReturn(List.of(root, reply)).when(transport).read(GitHubRequests.MESSAGES, PULL);
        when(removals.isRemoved(3, "7", null)).thenReturn(true);
        assertThat(provider.open(access, member)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
    }

    /** The comments and the threads are in the form that GitHub gives, one from REST and one from GraphQL. */
    @Test
    void aThreadHasItsStateAndItsPlaceAndOutlivesItsFirstComment() {
        var clients = mock(ConnectionClients.class);
        var removals = mock(Removals.class);
        var selection = mock(GitHubSelection.class);
        ItemReads.ItemAccess<GitHubScope> access = mock();
        var provider = new GitHubRead(
                mock(),
                mock(),
                selection,
                subjects,
                mock(),
                new GitHubDiscussion(clients, removals, selection),
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
                mock());
        var client = new Requests.ConnectionClient(OWNER, transport, GitHubWorkRequests.READS);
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
                List.of(),
                true,
                "base");
        when(selection.one(access, "44", true)).thenReturn(Optional.of(work));
        var resolved = Instant.parse("2026-02-01T00:00:00Z");
        var mirrored = new GitHubSelection.Times(Instant.EPOCH, resolved);
        when(selection.times(work)).thenReturn(Map.of("review:5", mirrored, "review:21", mirrored));
        when(transport.read(GitHubWorkRequests.REVISION, PULL)).thenReturn(revision("node", "head"));
        when(transport.read(
                        GitHubRequests.MESSAGES,
                        new Conversation(PULL.repository(), PULL.number(), false, Optional.empty())))
                .thenReturn(List.of(new Message(5, new Author(42), "Under the description", null, null, null, null)));
        var comments = JsonMapper.builder().build().readValue("""
                [{"id": 5, "user": {"id": 42}, "body": "Check the test", "created_at": "2026-01-01T00:00:00Z",
                  "pull_request_review_id": 17, "path": "A.java", "line": 9, "side": "RIGHT", "commit_id": "head"},
                 {"id": 6, "user": {"id": 7}, "body": "Done", "created_at": "2026-01-02T00:00:00Z",
                  "in_reply_to_id": 5, "path": "A.java", "line": 9, "side": "RIGHT", "commit_id": "head"},
                 {"id": 21, "user": {"id": 7}, "body": "The comment above is gone.", "in_reply_to_id": 20,
                  "created_at": "2026-01-03T00:00:00Z", "path": "B.java"}]
                """, Message[].class);
        when(transport.read(GitHubRequests.MESSAGES, PULL)).thenReturn(List.of(comments));
        when(transport.read(GitHubRequests.THREADS, PULL))
                .thenReturn(List.of(
                        new ReviewThread("first", 5, true, false, false),
                        new ReviewThread("second", 21, false, false, false)));

        var item = ItemParts.Address.item(work.kind(), work.id());
        var threads = ReadingContract.open(provider, access, item.parts(PartType.THREAD));
        assertThat(threads.gap()).isEmpty();
        assertThat(threads.value().parts())
                .extracting(ItemContent.Part::partKey, ItemContent.Part::fields)
                .as("an open thread has no time of an earlier resolution")
                .containsExactly(
                        tuple("review:5", Map.of("resolved", "true", "resolvedAt", resolved.toString())),
                        tuple("review:20", Map.of("resolved", "false")));
        var first = threads.value().parts().getFirst();
        assertThat(first.about())
                .isEqualTo(new ItemContent.About(
                        ItemContent.PartRef.of(PartType.CHANGED_FILE, "A.java"),
                        Optional.of(Location.lines(Location.Side.NEW, 9, 9)),
                        Optional.of("head")));
        assertThat(first.by())
                .isEqualTo(new ItemContent.Written(
                        new PersonIdentity(3, "42", null), null, Instant.parse("2026-01-01T00:00:00Z")));

        var talk = ReadingContract.open(provider, access, item.parts(PartType.COMMENT));
        assertThat(talk.value().parts())
                .as("a comment on a file stands in its thread, and one under the description in none")
                .extracting(ItemContent.Part::partKey, ItemContent.Part::parent)
                .containsExactly(
                        tuple("issue:5", null),
                        tuple("review:5", ItemContent.PartRef.of(PartType.THREAD, "review:5")),
                        tuple("review:6", ItemContent.PartRef.of(PartType.THREAD, "review:5")),
                        tuple("review:21", ItemContent.PartRef.of(PartType.THREAD, "review:20")));
        assertThat(talk.value().parts().get(1).fields())
                .containsEntry("review", "17")
                .doesNotContainKey("resolvedAt");

        var one = item.part(PartType.THREAD, "review:20");
        var opened = ReadingContract.open(provider, access, one);
        assertThat(opened.value().parts())
                .singleElement()
                .isEqualTo(threads.value().parts().getLast());
        when(transport.read(GitHubRequests.THREADS, PULL))
                .thenReturn(List.of(new ReviewThread("second", 21, true, false, false)));
        assertThat(provider.open(access, one.at(opened.value().version())))
                .as("a change of the state is a new version")
                .isEqualTo(ItemParts.Gap.UNAVAILABLE);

        when(removals.isRemoved(3, "7", null)).thenReturn(true);
        assertThat(provider.open(access, one))
                .as("nothing is left of a thread whose writers are all erased")
                .isEqualTo(ItemParts.Gap.UNAVAILABLE);
        when(transport.read(GitHubRequests.THREADS, PULL))
                .thenReturn(List.of(new ReviewThread("new", 99, false, false, false)));
        assertThat(ReadingContract.open(provider, access, item.parts(PartType.THREAD))
                        .gap())
                .as("a thread without its comment is not named")
                .contains(ItemParts.Gap.INCOMPLETE);
    }

    @Test
    void extractsLocalAndQualifiedReferencesBeforeTheTargetArrives() {
        var origin = URI.create("https://work.example");
        var source = origin.resolve("/group/App/pull/42");
        assertThat(read.references(origin, source, "Refs #17 group/api#6 and #17, not abc#8"))
                .extracting(uri -> read.destination(origin, uri).orElseThrow().key())
                .containsExactly("group/app#17", "group/api#6");
        assertThat(read.references(origin, origin.resolve("/group/App/discussions/8"), "Refs #17"))
                .containsExactly(origin.resolve("/group/App/issues/17"));
        assertThat(read.references(origin, origin.resolve("/orgs/group/projects/1"), "Refs #17 group/api#6"))
                .containsExactly(origin.resolve("/group/api/issues/6"));
        assertThat(read.destination(origin, origin.resolve("/unrelated"))).isEmpty();
    }

    @Test
    void aRepositoryIsItsFieldsAndItsVersionFollowsThem() {
        var selection = mock(GitHubSelection.class);
        ItemReads.ItemAccess<GitHubScope> access = mock();
        var provider = new GitHubRead(
                mock(), mock(), selection, subjects, mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock());
        var place = ItemParts.Address.item(ItemKind.GITHUB_REPOSITORY, "9");
        assertThat(provider.open(access, place))
                .as("a reader of none of its work")
                .isEqualTo(ItemParts.Gap.REFUSED);
        assertThat(provider.visibility(access, place)).isEmpty();

        when(selection.root(access, "9")).thenReturn(Optional.of(new GitHubSelection.Root("9", 5, "example/project")));
        var allowed = Set.of(Feature.ISSUES);
        when(access.parameters()).thenReturn(new GitHubScope(1, 2, false, Map.of(new Source(2, 5), allowed)));
        when(selection.repositoryFacts(access, 9, allowed)).thenReturn(Map.of("recentIssue", "true"));
        var first = ReadingContract.open(provider, access, place);
        assertThat(first.value().fields())
                .containsExactlyInAnyOrderEntriesOf(Map.of("name", "example/project", "recentIssue", "true"));
        assertThat(first.writers()).isEmpty();
        assertThat(provider.visibility(access, place)).contains("github:5:repository");
        var known = place.at(first.value().version());
        assertThat(provider.open(access, known)).isEqualTo(first);

        when(selection.repositoryFacts(access, 9, allowed)).thenReturn(Map.of());
        assertThat(provider.open(access, known)).as("a fact changed").isEqualTo(ItemParts.Gap.UNAVAILABLE);
        assertThat(provider.open(access, place.parts(PartType.FILE)))
                .as("a repository has no part")
                .isEqualTo(ItemParts.Gap.REFUSED);
        assertThat(provider.visibility(access, place.parts(PartType.FILE))).isEmpty();
        var found = provider.find(
                List.of(access), new ItemParts.Find(ItemKind.GITHUB_REPOSITORY, "", new ItemParts.Page(0, 10)));
        assertThat(found.gap()).contains(ItemParts.Gap.UNSUPPORTED);
    }

    @Test
    void theAuthorOfADiscussionWroteItsTitleAndThePersonWhoChoseTheAnswerDidNot() {
        var plans = mock(GitHubPlanningRead.class);
        var provider = new GitHubRead(
                mock(), mock(), mock(), subjects, mock(), mock(), mock(), mock(), mock(), mock(), mock(), plans);
        ItemReads.ItemAccess<GitHubScope> access = mock();
        var address = ItemParts.Address.item(ItemKind.GITHUB_DISCUSSION, "42");
        var author = new PersonIdentity(1, "7", null);
        var chooser = new PersonIdentity(1, "8", null);
        var content = new ItemContent(
                "42",
                "v1",
                Map.of("title", "Retry"),
                List.of(
                        new ItemContent.Person(ItemContent.Person.AUTHOR, author, null),
                        new ItemContent.Person(ItemContent.Person.ANSWER_CHOSEN_BY, chooser, null)),
                Map.of());
        when(plans.root(access, address))
                .thenReturn(Optional.of(new GitHubPlanningRead.Root(
                        address, "D", 1, 5, URI.create("https://github.com/o/r/discussions/1"), content, mock())));
        var opened = (ItemParts.Content) provider.open(access, address);
        assertThat(opened.fieldAuthors()).containsExactly(author);
        assertThat(opened.writers()).containsExactlyInAnyOrder(author, chooser);
    }

    @Test
    void shouldPageTheSameProjectsThatCountAndGetCanSee() {
        var selection = mock(GitHubSelection.class);
        var plans = mock(GitHubPlanningRead.class);
        var provider = new GitHubRead(
                mock(), mock(), selection, subjects, mock(), mock(), mock(), mock(), mock(), mock(), mock(), plans);
        ItemReads.ItemAccess<GitHubScope> access = mock();
        var address = ItemParts.Address.item(ItemKind.GITHUB_PROJECT, "42");
        var project = new GitHubPlanningRead.Root(
                address,
                "P",
                1,
                0,
                URI.create("https://github.com/orgs/example/projects/1"),
                new ItemContent("42", "v1", Map.of(), List.of(), Map.of()),
                mock());
        when(selection.count(access)).thenReturn(2L);
        when(plans.count(access)).thenReturn(2L);
        when(plans.list(access, 1, 1)).thenReturn(List.of(project));
        when(plans.one(access, "42")).thenReturn(Optional.of(project));
        assertThat(provider.count(access)).isEqualTo(4L);
        assertThat(provider.list(access, 3, 1))
                .containsExactly(provider.get(access, "42").orElseThrow());
    }
}
