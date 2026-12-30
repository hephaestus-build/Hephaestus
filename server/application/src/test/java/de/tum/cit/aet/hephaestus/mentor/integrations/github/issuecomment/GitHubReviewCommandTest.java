package de.tum.cit.aet.hephaestus.mentor.integrations.github.issuecomment;

import static de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt.handleIn;
import static de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt.receivedAt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.mentor.scm.ReviewCommandPublisher;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubWaitingEvents;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.dto.GitHubIssueCommentEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.PullRequestItems;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorQuery;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCommand;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** {@code /hephaestus review} on a new pull request comment asks for a review, as it does on a GitLab merge request. */
class GitHubReviewCommandTest extends BaseUnitTest {
    private static final long WORKSPACE_ID = 5L;
    private static final long PROVIDER_ID = 3L;
    private static final long PULL_REQUEST_ID = 70L;
    private static final long ITEM_ID = 80L;

    private final ProcessingContextFactory contexts = mock(ProcessingContextFactory.class);
    private final GitHubIssueCommentProcessor comments = mock(GitHubIssueCommentProcessor.class);
    private final PullRequestRepository pullRequests = mock(PullRequestRepository.class);
    private final PullRequestItems items = mock(PullRequestItems.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final GitHubIssueCommentEventHandler handler = new GitHubIssueCommentEventHandler(
            contexts,
            mock(GitHubIssueProcessor.class),
            comments,
            pullRequests,
            new ReviewCommandPublisher(
                    Optional.of(mock(StoredEvents.class)),
                    mock(Removals.class),
                    items,
                    events,
                    mock(RepositoryMonitorQuery.class)),
            mock(GitHubWaitingEvents.class));

    @Test
    void shouldRequireBothTimesWhenSyncFindsACommand() {
        assertThat(ReviewCommand.matchesNewlySynced("/hephaestus review", Instant.now(), null))
                .isFalse();
    }

    @BeforeEach
    void workspaceItem() {
        lenient().when(comments.storeDelivery(any(), any(), any())).thenAnswer(call -> {
            GitHubCommentDTO delivered = call.getArgument(0);
            return delivered.body();
        });
        Repository repository = TestEntities.repository(60L, "HephaestusTest/TestRepository");
        lenient()
                .when(contexts.forWebhookEvent(any(), any()))
                .thenReturn(Optional.of(new ProcessingContext(
                        WORKSPACE_ID,
                        repository,
                        PROVIDER_ID,
                        IdentityProviderType.GITHUB,
                        Instant.now(),
                        "test",
                        "created",
                        DataSource.WEBHOOK,
                        null)));
        var pullRequest = TestEntities.pullRequest(PULL_REQUEST_ID, 1, "A pull request");
        lenient().when(pullRequests.findByRepositoryIdAndNumber(60L, 1)).thenReturn(Optional.of(pullRequest));
        lenient()
                .when(items.find(WORKSPACE_ID, 8L, PULL_REQUEST_ID))
                .thenReturn(Optional.of(new ItemRef(
                        WORKSPACE_ID,
                        ITEM_ID,
                        new ItemKind("scm.pull_request"),
                        PULL_REQUEST_ID,
                        null,
                        null,
                        8L,
                        "GITHUB")));
    }

    @Test
    void shouldAskForAReviewWhenANewCommentIsExactlyTheCommand() throws IOException {
        handleIn(
                WORKSPACE_ID,
                8L,
                handler,
                event("created", " /Hephaestus Review \n", "User"),
                receivedAt(Instant.now()));

        var published = ArgumentCaptor.forClass(BotCommandReceivedEvent.class);
        verify(events).publishEvent(published.capture());
        assertThat(published.getValue())
                .isEqualTo(new BotCommandReceivedEvent(
                        IntegrationKind.GITHUB,
                        WORKSPACE_ID,
                        ITEM_ID,
                        PROVIDER_ID,
                        231938035L,
                        3477004001L,
                        "HephaestusTest/TestRepository#1"));
    }

    @Test
    void shouldStoreTheCommentButNotAskWhenTheDeliveryWaitedTooLong() throws IOException {
        handleIn(
                WORKSPACE_ID,
                8L,
                handler,
                event("created", "/hephaestus review", "User"),
                new TestEventAttempt(Instant.now(), new PassThroughTransactionTemplate(), true));

        verify(comments).storeDelivery(any(), any(), any());
        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void shouldNotAskWhenTheDeliveryHasNoConnection() throws IOException {
        handleIn(WORKSPACE_ID, handler, event("created", "/hephaestus review", "User"), receivedAt(Instant.now()));

        verify(comments).storeDelivery(any(), any(), any());
        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void shouldNotAskWhenTheCommentWasEdited() throws IOException {
        handleIn(WORKSPACE_ID, 8L, handler, event("edited", "/hephaestus review", "User"), receivedAt(Instant.now()));

        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void shouldNotAskWhenABotWroteTheComment() throws IOException {
        handleIn(WORKSPACE_ID, 8L, handler, event("created", "/hephaestus review", "Bot"), receivedAt(Instant.now()));

        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void shouldNotAskWhenTheCommentSaysMoreThanTheCommand() throws IOException {
        handleIn(
                WORKSPACE_ID,
                8L,
                handler,
                event("created", "/hephaestus review please", "User"),
                receivedAt(Instant.now()));

        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void shouldNotAskWhenTheWorkspaceHasNoItemForThePullRequest() throws IOException {
        when(items.find(WORKSPACE_ID, 8L, PULL_REQUEST_ID)).thenReturn(Optional.empty());

        handleIn(WORKSPACE_ID, 8L, handler, event("created", "/hephaestus review", "User"), receivedAt(Instant.now()));

        verify(events, never()).publishEvent(any(Object.class));
    }

    /** The recorded pull request comment delivery, with its action, body and author type replaced. */
    private static GitHubIssueCommentEventDTO event(String action, String body, String authorType) throws IOException {
        var mapper = JsonMapper.builder().build();
        String json = new ClassPathResource("github/issue_comment.created.pull-request.json")
                .getContentAsString(StandardCharsets.UTF_8);
        var payload = (ObjectNode) mapper.readTree(json);
        payload.put("action", action);
        var comment = (ObjectNode) payload.get("comment");
        comment.put("body", body);
        ((ObjectNode) comment.get("user")).put("type", authorType);
        return mapper.treeToValue(payload, GitHubIssueCommentEventDTO.class);
    }
}
