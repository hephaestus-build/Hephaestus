package de.tum.cit.aet.hephaestus.work.scm.github.pullrequest;

import static de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt.handle;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.dto.GitHubPullRequestEventDTO;
import java.time.ZonedDateTime;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

class GitHubPullRequestEventHandlerTest extends BaseUnitTest {

    @Mock
    private ProcessingContextFactory contextFactory;

    @Mock
    private GitHubPullRequestProcessor prProcessor;

    @Mock
    private GitHubPullRequestSyncService syncService;

    @Mock
    private EventPayloadDeserializer deserializer;

    @Mock
    private TransactionTemplate transactionTemplate;

    @Test
    void shouldDateTheReviewRequestsByWhenTheInboxStoredTheEvent() throws Exception {
        GitHubPullRequestEventDTO event = JsonMapper.builder()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .build()
                .readValue(
                        new ClassPathResource("github/pull_request.review_requested.json").getInputStream(),
                        GitHubPullRequestEventDTO.class);
        ZonedDateTime storedAt = ZonedDateTime.parse("2025-11-01T23:31:41Z");
        ProviderEvent msg = mock(ProviderEvent.class);
        when(msg.subject()).thenReturn("github.HephaestusTest.demo-repository.pull_request");
        when(msg.receivedAt()).thenReturn(storedAt.toInstant());
        when(deserializer.deserialize(msg, GitHubPullRequestEventDTO.class)).thenReturn(event);
        when(contextFactory.forWebhookEvent(event))
                .thenReturn(Optional.of(ProcessingContext.forWebhook(
                        1L, new Repository(), "review_requested", IdentityProviderType.GITHUB)));
        when(transactionTemplate.execute(any()))
                .thenAnswer(invocation -> invocation
                        .<TransactionCallback<?>>getArgument(0)
                        .doInTransaction(mock(TransactionStatus.class)));

        handle(new GitHubPullRequestEventHandler(contextFactory, prProcessor, syncService, transactionTemplate), msg);

        verify(prProcessor)
                .process(
                        eq(event.pullRequest()),
                        argThat(context -> storedAt.toInstant().equals(context.observedAt())));
    }
}
