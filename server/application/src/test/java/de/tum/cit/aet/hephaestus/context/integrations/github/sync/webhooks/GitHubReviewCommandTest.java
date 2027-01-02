package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks;

import static de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt.handleIn;
import static de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt.receivedAt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCommand;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCommandStored;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubTestEntities;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubWaitingEvents;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.dto.GitHubIssueCommentEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** {@code /hephaestus review} on a new pull request comment asks for a review, as it does on a GitLab merge request. */
class GitHubReviewCommandTest extends BaseUnitTest {
    private static final long WORKSPACE_ID = 5L;
    private static final long PROVIDER_ID = 3L;
    private static final long PULL_REQUEST_ID = 70L;

    private final ProcessingContextFactory contexts = mock(ProcessingContextFactory.class);
    private final GitHubIssueCommentProcessor comments = mock(GitHubIssueCommentProcessor.class);
    private final PullRequestRepository pullRequests = mock(PullRequestRepository.class);
    private final PullRequest pullRequest = GitHubTestEntities.pullRequest(PULL_REQUEST_ID, 1, "A pull request");
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final GitHubIssueCommentEventHandler handler = new GitHubIssueCommentEventHandler(
            contexts,
            mock(GitHubIssueProcessor.class),
            comments,
            pullRequests,
            events,
            mock(GitHubWaitingEvents.class),
            mock());

    @Test
    void shouldRequireBothTimesWhenSyncFindsACommand() {
        assertThat(ReviewCommand.matchesNewlySynced("/hephaestus review", Instant.now(), null))
                .isFalse();
    }

    @BeforeEach
    void storedPullRequest() {
        pullRequest.setNativeId(2956850041L);
        lenient().when(comments.storeDelivery(any(), any(), any())).thenAnswer(call -> {
            GitHubCommentDTO delivered = call.getArgument(0);
            return delivered.body();
        });
        Repository repository = GitHubTestEntities.repository(60L, "HephaestusTest/TestRepository");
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
        lenient().when(pullRequests.findByRepositoryIdAndNumber(60L, 1)).thenReturn(Optional.of(pullRequest));
    }

    @Test
    void shouldAskForAReviewWhenANewCommentIsExactlyTheCommand() throws IOException {
        handleIn(
                WORKSPACE_ID,
                8L,
                handler,
                event("created", " /Hephaestus Review \n", "User"),
                receivedAt(Instant.now()));

        verify(events)
                .publishEvent(new ReviewCommandStored(
                        IntegrationKind.GITHUB,
                        WORKSPACE_ID,
                        8L,
                        PROVIDER_ID,
                        PULL_REQUEST_ID,
                        231938035L,
                        3477004001L,
                        "issue:3477004001"));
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

    /** The recorded pull request comment delivery, with its action, body and author type replaced. */
    private static GitHubIssueCommentEventDTO event(String action, String body, String authorType) throws IOException {
        var mapper = JsonMapper.builder().build();
        String json = new ClassPathResource("integrations/github/issue_comment.created.pull-request.json")
                .getContentAsString(StandardCharsets.UTF_8);
        var payload = (ObjectNode) mapper.readTree(json);
        payload.put("action", action);
        var comment = (ObjectNode) payload.get("comment");
        comment.put("body", body);
        ((ObjectNode) comment.get("user")).put("type", authorType);
        return mapper.treeToValue(payload, GitHubIssueCommentEventDTO.class);
    }
}
