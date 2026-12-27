package de.tum.cit.aet.hephaestus.delivery.scm.github.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.delivery.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.ThreadChange;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.GraphQlTransportException;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

/** The GitHub side of the thread resolution contract: read the thread, change it only when needed, confirm it. */
class GitHubThreadResolutionTest extends BaseUnitTest {
    private static final FeedbackTarget TARGET = ScmFeedbackFixtures.target(
            new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1L, null, 1L), "owner/repo#42", "b".repeat(40));
    private static final String THREAD = "PRRT_1";
    private static final String NOTE = "PRRC_1";
    private static final String BOT = "41898282";

    private final GitHubCalls gitHub = mock(GitHubCalls.class);
    private final GitHubCalls.Access access = mock(GitHubCalls.Access.class);
    private final OutboundEgressGuard guard = mock(OutboundEgressGuard.class);
    private final List<String> mutations = new ArrayList<>();
    private @Nullable Map<String, Object> thread;
    private boolean confirms = true;

    /** GitHub answers no call while this is set. */
    private boolean limited;

    private GitHubThreadResolutionWriter writer;

    @BeforeEach
    void setUp() {
        writer = new GitHubThreadResolutionWriter(gitHub, guard, ScmFeedbackFixtures.resolver());
        var client = mock(HttpGraphQlClient.class);
        lenient().when(gitHub.ofWorkspace(1L)).thenReturn(access);
        lenient().when(access.graphQl(any())).thenReturn(client);
        lenient().when(access.graphQl(any(), any())).thenReturn(client);
        lenient().when(client.document(anyString())).thenAnswer(call -> {
            String document = call.getArgument(0);
            var request = mock(GraphQlClient.RequestSpec.class);
            lenient().when(request.variable(anyString(), any())).thenReturn(request);
            lenient()
                    .when(request.execute())
                    .thenAnswer(execute -> limited
                            ? Mono.error(new GraphQlTransportException(
                                    new ProviderReply.ThrottleException(
                                            Instant.now().plusSeconds(60)),
                                    mock(ClientGraphQlRequest.class)))
                            : Mono.just(answer(document)));
            return request;
        });
        thread = thread(false, NOTE, true);
        lenient().when(guard.deliveryAllowed(anyString())).thenReturn(true);
    }

    @Test
    void shouldReadOwnedThreadStatesWithoutEnteringTheWritePath() {
        assertThat(writer.readResolved(TARGET, copy())).isFalse();
        thread = thread(true, NOTE, true);
        assertThat(writer.readResolved(TARGET, copy())).isTrue();
        thread = thread(true, "PRRC_other", true);
        assertThat(writer.readResolved(TARGET, copy())).isNull();
        assertThat(mutations).isEmpty();
        verify(guard, never()).deliveryAllowed(anyString());
    }

    @Test
    void shouldResolveAnOwnedThreadAndConfirmItsState() {
        assertThat(writer.resolveThread(TARGET, copy(), true, BOT).outcome()).isEqualTo(ThreadChange.Outcome.DONE);
        assertThat(mutations).containsExactly("ResolveFeedbackThread");
        verify(guard).deliveryAllowed("github.resolve-feedback-thread");
    }

    @Test
    void shouldReopenAThreadItResolved() {
        thread = thread(true, NOTE, true, true, Long.parseLong(BOT));

        assertThat(writer.resolveThread(TARGET, copy(), false, BOT).outcome()).isEqualTo(ThreadChange.Outcome.DONE);
        assertThat(mutations).containsExactly("ReopenFeedbackThread");
        verify(guard).deliveryAllowed("github.reopen-feedback-thread");
    }

    @Test
    void shouldCountAThreadAlreadyInTheAskedStateAsDoneWithoutWriting() {
        thread = thread(true, NOTE, true);

        assertThat(writer.resolveThread(TARGET, copy(), true, BOT).outcome()).isEqualTo(ThreadChange.Outcome.DONE);
        assertThat(mutations).isEmpty();
        verify(guard, never()).deliveryAllowed(anyString());
    }

    @Test
    void shouldNotChangeAThreadThatDoesNotStartWithTheOwnedNote() {
        thread = thread(false, "PRRC_other", true);
        assertThat(writer.resolveThread(TARGET, copy(), true, BOT).outcome()).isEqualTo(ThreadChange.Outcome.NOT_OWNED);

        thread = thread(false, NOTE, false);
        assertThat(writer.resolveThread(TARGET, copy(), true, BOT).outcome())
                .isEqualTo(ThreadChange.Outcome.WRITTEN_BY_ANOTHER_ACCOUNT);
        assertThat(mutations).isEmpty();
    }

    @Test
    void shouldNotResolveAThreadWhereAPersonRepliedAfterTheNoteButStillReopenOne() {
        thread = thread(false, NOTE, true, false);
        assertThat(writer.resolveThread(TARGET, copy(), true, BOT).outcome()).isEqualTo(ThreadChange.Outcome.REPLIED);
        assertThat(mutations).isEmpty();

        thread = thread(true, NOTE, true, false, Long.parseLong(BOT));
        assertThat(writer.resolveThread(TARGET, copy(), false, BOT).outcome()).isEqualTo(ThreadChange.Outcome.DONE);
        assertThat(mutations).containsExactly("ReopenFeedbackThread");
    }

    @Test
    void shouldWriteNothingWhileSilentModeHoldsWrites() {
        when(guard.deliveryAllowed(anyString())).thenReturn(false);

        assertThat(writer.resolveThread(TARGET, copy(), true, BOT).outcome()).isEqualTo(ThreadChange.Outcome.DEFERRED);
        assertThat(mutations).isEmpty();
    }

    @Test
    void shouldDeferTheChangeWhenSilentModeStartsBetweenTheCheckAndTheSend() {
        var answers = List.of(false, true).iterator();
        var silentNow = EgressGuards.of(answers::next, () -> false);
        var sent = new AtomicInteger();
        var silent = GitHubCallsFixture.over(
                        (request, _) -> {
                            sent.incrementAndGet();
                            return Mono.error(new AssertionError("The write must stay here"));
                        },
                        "token")
                .ofWorkspace(1L);
        when(access.graphQl(any(), any()))
                .thenAnswer(call -> silent.graphQl(Duration.ofSeconds(5), call.<ProviderWriteGuard>getArgument(1)));

        var change = new GitHubThreadResolutionWriter(gitHub, silentNow, ScmFeedbackFixtures.resolver())
                .resolveThread(TARGET, copy(), true, BOT);

        assertThat(change.outcome()).isEqualTo(ThreadChange.Outcome.DEFERRED);
        assertThat(sent).hasValue(0);
        assertThat(answers.hasNext()).as("the send asked again").isFalse();
    }

    @Test
    void shouldNeitherReopenNorClaimAThreadThatAPersonResolved() {
        thread = thread(true, NOTE, true, true, 7L);
        assertThat(writer.resolveThread(TARGET, copy(), false, BOT).outcome()).isEqualTo(ThreadChange.Outcome.TAKEN);
        assertThat(writer.resolveThread(TARGET, copy(), true, BOT).outcome()).isEqualTo(ThreadChange.Outcome.TAKEN);
        assertThat(mutations).isEmpty();
    }

    @Test
    void shouldNotReopenAThreadWhenGitHubNamesNoResolver() {
        thread = thread(true, NOTE, true);

        assertThat(writer.resolveThread(TARGET, copy(), false, BOT).outcome()).isEqualTo(ThreadChange.Outcome.TAKEN);
        assertThat(mutations).isEmpty();
    }

    @Test
    void shouldCountAResolveByTheTokensOwnUserAsItsOwn() {
        thread = thread(true, NOTE, true, true, Long.parseLong(BOT));

        assertThat(writer.resolveThread(TARGET, copy(), true, BOT).outcome()).isEqualTo(ThreadChange.Outcome.DONE);
    }

    @Test
    void shouldNotResolveAThreadWhereAPersonRepliedBeforeALaterCommentOfTheAccount() {
        var replied = new HashMap<>(thread(false, NOTE, true));
        replied.put("comments", comments(NOTE, true, List.of(false, true)));
        thread = replied;

        assertThat(writer.resolveThread(TARGET, copy(), true, BOT).outcome()).isEqualTo(ThreadChange.Outcome.REPLIED);
        assertThat(mutations).isEmpty();
    }

    @Test
    void shouldNotResolveAThreadLongerThanOneRead() {
        var longer = new HashMap<>(thread(false, NOTE, true));
        longer.put(
                "comments", Map.of("totalCount", 101, "nodes", List.of(Map.of("id", NOTE, "viewerDidAuthor", true))));
        thread = longer;

        assertThat(writer.resolveThread(TARGET, copy(), true, BOT).outcome()).isEqualTo(ThreadChange.Outcome.REPLIED);
        assertThat(mutations).isEmpty();
    }

    @Test
    void shouldReportARemovedThreadGone() {
        thread = null;

        assertThat(writer.resolveThread(TARGET, copy(), true, BOT).outcome()).isEqualTo(ThreadChange.Outcome.GONE);
        assertThat(mutations).isEmpty();
    }

    @Test
    void shouldLeaveAnUnconfirmedChangeTransient() {
        confirms = false;

        assertThat(writer.resolveThread(TARGET, copy(), true, BOT).outcome()).isEqualTo(ThreadChange.Outcome.TRANSIENT);
    }

    @Test
    void shouldDeferTheChangeWhileGitHubLimitsItsCalls() {
        limited = true;

        assertThat(writer.resolveThread(TARGET, copy(), true, BOT).outcome()).isEqualTo(ThreadChange.Outcome.DEFERRED);
        assertThat(writer.readResolved(TARGET, copy())).isNull();
        assertThat(mutations).isEmpty();
    }

    @Test
    void shouldActAsTheViewerOfItsToken() {
        assertThat(writer.actor(TARGET)).isEqualTo(BOT);
    }

    @Test
    void shouldDeclareWhetherItReopensThreads() {
        // GitHub names the account that reopened a thread.
        assertThat(writer.reopensThreads()).isTrue();
    }

    private static CopyReceipt copy() {
        return new CopyReceipt(UUID.randomUUID(), CopyDisposition.POSTED, NOTE, null, true, null, THREAD);
    }

    private static Map<String, Object> thread(boolean resolved, String firstNote, boolean ownFirst) {
        return thread(resolved, firstNote, ownFirst, ownFirst);
    }

    private static Map<String, Object> thread(boolean resolved, String firstNote, boolean ownFirst, boolean ownLatest) {
        return thread(resolved, firstNote, ownFirst, ownLatest, null);
    }

    /** {@code resolver} is the id of the account that resolved the thread, a person or a bot; null when GitHub names none. */
    private static Map<String, Object> thread(
            boolean resolved, String firstNote, boolean ownFirst, boolean ownLatest, @Nullable Long resolver) {
        var thread = new HashMap<String, Object>();
        thread.put("resolvedBy", resolver == null ? null : Map.of("databaseId", resolver));
        thread.putAll(Map.of(
                "__typename",
                "PullRequestReviewThread",
                "id",
                THREAD,
                "isResolved",
                resolved,
                "comments",
                comments(firstNote, ownFirst, ownLatest ? List.of() : List.of(false))));
        return thread;
    }

    /** The owned note, then later comments, each by the token account or not. */
    private static Map<String, Object> comments(String firstNote, boolean ownFirst, List<Boolean> later) {
        var nodes = new ArrayList<Map<String, Object>>();
        nodes.add(Map.of("id", firstNote, "viewerDidAuthor", ownFirst));
        for (int index = 0; index < later.size(); index++)
            nodes.add(Map.of("id", "PRRC_later_" + index, "viewerDidAuthor", later.get(index)));
        return Map.of("totalCount", nodes.size(), "nodes", nodes);
    }

    private ClientGraphQlResponse answer(String document) {
        var fields = new HashMap<String, Object>();
        if (document.startsWith("query FeedbackThreadActor")) fields.put("viewer.databaseId", 41898282);
        else if (document.startsWith("query ReadFeedbackThread")) fields.put("node", thread);
        else {
            boolean resolve = document.startsWith("mutation ResolveFeedbackThread");
            mutations.add(resolve ? "ResolveFeedbackThread" : "ReopenFeedbackThread");
            String field = resolve ? "resolveReviewThread" : "unresolveReviewThread";
            fields.put(field + ".thread.id", THREAD);
            fields.put(field + ".thread.isResolved", confirms == resolve);
        }
        var response = mock(ClientGraphQlResponse.class);
        lenient().when(response.getErrors()).thenReturn(List.of());
        lenient().when(response.field(anyString())).thenAnswer(call -> {
            var field = mock(ClientResponseField.class);
            lenient().when(field.getValue()).thenReturn(fields.get(call.getArgument(0)));
            return field;
        });
        return response;
    }
}
