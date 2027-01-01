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
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemMembers;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Author;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Message;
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

class GitHubReadTest extends BaseUnitTest {
    private static final Conversation PULL = new Conversation("example/project", 7, true, Optional.empty());
    private static final Requests.Receiver OWNER = new Requests.Receiver(1, 2);
    private final Requests.Transport transport = mock();
    private final GitHubSubjects subjects = mock();
    private final GitHubIntegration configuration = new GitHubIntegration();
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
        var root =
                new ItemParts.Address(ItemKind.GITHUB_PULL_REQUEST, "44", "checks", Optional.empty(), Optional.empty());
        var first = check("run1", 1L, "success");
        var second = check("run2", 2L, "failure");
        pull.observeHeadCheckRuns(new HeadCheckRuns(head, List.of(first, second), false, Instant.EPOCH, null));
        var runs = GitHubSelection.checks(pull);
        var hits = runs.search(new ItemParts.Search(root, "Build", new ItemParts.Page(0, 10)));
        assertThat(hits.items())
                .extracting(address -> address.member().orElseThrow())
                .containsExactly("run1", "run2");
        assertThat(hits.gap()).contains(ItemParts.Gap.INCOMPLETE);
        var failure = hits.items().getLast();
        var report = (ItemParts.Content) runs.open(failure);
        assertThat(report.value().parts()).extracting(part -> part.content()).contains("failure", "2", head);

        var retry = check("run3", 2L, "success");
        pull.observeHeadCheckRuns(new HeadCheckRuns(head, List.of(first, retry), true, Instant.EPOCH, null));
        pull.setHeadCheckSha(head);
        pull.setHeadCheckState(CheckState.SUCCESS);
        var passing = GitHubSelection.checks(pull);
        assertThat(passing.open(failure)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        var passed = (ItemParts.Content) passing.open(root);
        assertThat(passed.gap()).isEmpty();
        assertThat(passed.value().parts()).extracting(part -> part.content()).contains("SUCCESS");
        pull.setHeadRefOid("c".repeat(40));
        var changed = GitHubSelection.checks(pull);
        assertThat(changed.open(root.at(passed.value().version()))).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        var pending = (ItemParts.Content) changed.open(root);
        assertThat(pending.gap()).contains(ItemParts.Gap.INCOMPLETE);
        assertThat(pending.value().parts()).extracting(part -> part.content()).doesNotContain("SUCCESS", "Build");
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
        var integration = configuration.gitHubWork(read, mock(), new GitHubObservations(), new GitHubActions(subjects));
        var client = new Requests.ConnectionClient(
                OWNER, transport, integration.connect().reads());
        return integration.current(client, "44", thread);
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
        ItemReads.ItemAccess<GitHubSelection.Scope> access = mock();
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
        var whole = (ItemParts.Content) references.during(() -> provider.open(access, discussion));
        assertThat(references.entries())
                .containsExactlyInAnyOrder(
                        new DiscussionEntries.Entry(DiscussionEntries.Kind.INLINE_COMMENT, 5),
                        new DiscussionEntries.Entry(DiscussionEntries.Kind.INLINE_COMMENT, 6));
        assertThat(whole.gap()).isEmpty();
        assertThat(whole.value().parts()).allMatch(field -> field.byline() != null);
        assertThat(whole.value().parts()).extracting(part -> part.place()).contains("review:5:body", "review:6:body");
        // The names are those of the events, or a question would not find itself.
        assertThat(provider.discussion(access, discussion).orElseThrow().messages())
                .extracting(
                        ItemParts.Posted::thread, ItemParts.Posted::id, ItemParts.Posted::top, ItemParts.Posted::text)
                .containsExactlyInAnyOrder(
                        tuple("5", "review:5", false, root.body()), tuple("5", "review:6", false, reply.body()));
        var member = new ItemParts.Address(
                ItemKind.GITHUB_PULL_REQUEST, "44", "discussion", Optional.of("review:6"), Optional.empty());
        var answer = (ItemParts.Content) provider.open(access, member);
        assertThat(answer.value().parts())
                .extracting(part -> part.place())
                .containsExactly("thread", "createdAt", "body");
        assertThat(answer.value().parts().getLast().content()).isEqualTo(reply.body());
        assertThat(answer.value().parts()).allMatch(field -> field.byline() != null);
        assertThat(answer.writers()).containsExactly(new PersonIdentity(3, "7", null));
        var pinned = member.at(answer.value().version());
        assertThat(provider.query(access, new ItemParts.Search(member, "limit", new ItemParts.Page(0, 10)))
                        .items())
                .containsExactly(pinned);
        assertThat(provider.open(access, pinned)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        when(transport.read(GitHubRequests.MESSAGES, issue))
                .thenReturn(List.of(new Message(9, new Author(42), null, null, null, null, null)));
        var partial = (ItemParts.Content) provider.open(access, discussion);
        assertThat(partial.gap()).contains(ItemParts.Gap.INCOMPLETE);
        assertThat(partial.value().parts()).extracting(part -> part.place()).contains("review:5:body");
        var review = new GitHubSelection.Submission(
                2,
                8,
                work.repository(),
                work.number(),
                "51",
                "44",
                work.version(),
                new ItemMembers.Member("17", List.of(), Set.of()));
        when(selection.submission(access, "51")).thenReturn(Optional.of(review));
        var reviewComments = new ItemParts.Address(
                ItemKind.GITHUB_PULL_REQUEST_REVIEW, "51", "discussion", Optional.empty(), Optional.empty());
        var own = new Message(10, new Author(7), "On this review", null, null, Instant.EPOCH, 17L);
        var other = new Message(11, new Author(7), "Another review", null, null, Instant.EPOCH, 18L);
        when(transport.read(GitHubRequests.MESSAGES, PULL)).thenReturn(List.of(own, other, reply));
        var selected = (ItemParts.Content) provider.open(access, reviewComments);
        assertThat(selected.value().parts())
                .extracting(part -> part.content())
                .contains("On this review")
                .doesNotContain("Another review", "The description explains the limit.");
        assertThat(selected.gap()).contains(ItemParts.Gap.INCOMPLETE);
        var query = new ItemParts.Search(reviewComments, "review", new ItemParts.Page(0, 10));
        var matches = provider.query(access, query).items();
        assertThat(matches).extracting(item -> item.member().orElseThrow()).containsExactly("review:10");

        assertThat(provider.open(access, matches.getFirst())).isInstanceOf(ItemParts.Content.class);
        var unrelated = new ItemParts.Address(
                ItemKind.GITHUB_PULL_REQUEST_REVIEW, "51", "discussion", Optional.of("review:11"), Optional.empty());
        assertThat(provider.open(access, unrelated)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        // The head moved since the review. Its comments are still those of the pull request, where somebody can delete
        // one.
        when(selection.submission(access, "51"))
                .thenReturn(Optional.of(new GitHubSelection.Submission(
                        2, 8, work.repository(), work.number(), "51", "44", "older", review.review())));
        when(transport.read(GitHubRequests.MESSAGES, issue)).thenReturn(List.of());
        assertThat(provider.discussion(access, reviewComments)).hasValueSatisfying(talk -> {
            assertThat(talk.messages())
                    .extracting(ItemParts.Posted::item, ItemParts.Posted::id)
                    .containsExactlyInAnyOrder(
                            tuple("44", "review:10"), tuple("44", "review:11"), tuple("44", "review:6"));
            assertThat(talk.complete()).containsExactly("44");
        });
        when(transport.read(GitHubRequests.MESSAGES, PULL)).thenReturn(List.of(other, reply));
        assertThat(provider.discussion(access, reviewComments).orElseThrow().messages())
                .extracting(ItemParts.Posted::id)
                .doesNotContain("review:10");
        // Another comment arrives during the read. The first one is still there.
        when(transport.read(GitHubWorkRequests.REVISION, PULL))
                .thenReturn(revision("node", "head"), revision("node", "next"), revision("node", "next"));
        assertThat(provider.open(access, member)).isInstanceOf(ItemParts.Content.class);
        var heads = new AtomicInteger();
        when(transport.read(GitHubWorkRequests.REVISION, PULL))
                .thenAnswer(_ -> revision("node", "head" + heads.incrementAndGet()));
        assertThatThrownBy(() -> provider.open(access, member)).isInstanceOf(ItemParts.AwayException.class);
        assertThatThrownBy(() -> provider.discussion(access, discussion)).isInstanceOf(ItemParts.AwayException.class);
        when(transport.read(GitHubWorkRequests.REVISION, PULL)).thenReturn(revision("node", "head"));
        // A limit of GitHub is no answer about the comments.
        var limit = Instant.parse("2026-04-04T12:00:00Z");
        when(transport.read(GitHubRequests.MESSAGES, PULL)).thenThrow(new ProviderReply.ThrottleException(limit));
        assertThatThrownBy(() -> provider.discussion(access, discussion))
                .isInstanceOfSatisfying(
                        ItemParts.AwayException.class,
                        away -> assertThat(away.until()).isEqualTo(limit));
        assertThatThrownBy(() -> provider.open(access, member)).isInstanceOf(ItemParts.AwayException.class);
        doThrow(new SecurityException()).when(transport).read(GitHubRequests.MESSAGES, PULL);
        assertThat(provider.discussion(access, discussion)).isEmpty();
        assertThat(provider.open(access, member)).isEqualTo(ItemParts.Gap.REFUSED);
        doReturn(List.of(own, other, reply)).when(transport).read(GitHubRequests.MESSAGES, PULL);
        when(removals.isRemoved(3, "7", null)).thenReturn(true);
        assertThat(provider.open(access, matches.getFirst())).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        when(transport.read(GitHubRequests.MESSAGES, PULL)).thenReturn(List.of(root, reply));
        assertThat(provider.open(access, member)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
    }

    @Test
    void extractsLocalAndQualifiedReferencesBeforeTheTargetArrives() {
        var origin = URI.create("https://work.example");
        var source = origin.resolve("/group/App/pull/42");
        assertThat(read.references(origin, source, "Refs #17 group/api#6 and #17, not abc#8"))
                .extracting(uri -> read.destination(origin, uri).orElseThrow().key())
                .containsExactly("group/app#17", "group/api#6");
        assertThat(read.destination(origin, origin.resolve("/unrelated"))).isEmpty();
    }
}
