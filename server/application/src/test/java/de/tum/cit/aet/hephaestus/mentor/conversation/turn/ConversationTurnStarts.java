package de.tum.cit.aet.hephaestus.mentor.conversation.turn;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunsFixtures;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Starts Hephaestus turns in a test as a worker does, with an admission that admits every turn on the test model. */
public final class ConversationTurnStarts {

    private ConversationTurnStarts() {}

    /** A starter that admits every turn on the test model. */
    public static ConversationTurnStarter admitting(ApplicationContext beans, MeterRegistry metrics) {
        ConversationAdmission admission = mock(ConversationAdmission.class);
        when(admission.admit(anyLong(), anyLong())).thenReturn(LlmCatalogTestFixtures.admittedConversationConfig());
        return new ConversationTurnStarter(
                beans.getBean(ConversationTurnService.class),
                admission,
                beans.getBean(ConversationTurnAccess.class),
                beans.getBean(Removals.class),
                metrics,
                mock(RunModelStarts.class));
    }

    /** A starter that admits each turn as the server does: on the model that the person's choice routes to now. */
    public static ConversationTurnStarter routing(ApplicationContext beans, MeterRegistry metrics) {
        return new ConversationTurnStarter(
                beans.getBean(ConversationTurnService.class),
                beans.getBean(ConversationAdmission.class),
                beans.getBean(ConversationTurnAccess.class),
                beans.getBean(Removals.class),
                metrics,
                mock(RunModelStarts.class));
    }

    /**
     * Claims, admits and bounds this fixture's subject in one transaction, as its sandbox's pull does. A turn of another
     * test takes no slot of it.
     */
    public static Optional<ConversationTurnStarter.StartedTurn> start(
            ApplicationContext beans, ConversationTurnStarter starter, long workspaceId, UUID conversationId) {
        return Objects.requireNonNull(beans.getBean(TransactionTemplate.class).execute(status -> {
            var account = beans.getBean(ConversationRepository.class)
                    .findAccountIdByIdAndWorkspaceId(conversationId, workspaceId);
            if (account.isEmpty()
                    || !beans.getBean(Removals.class).holdForAccount(account.get(), Removals.AccountWrite.CONTENT))
                return Optional.empty();
            return AgentRunsFixtures.withoutTurnCap(beans)
                    .claimSubject(workspaceId, TurnRunsAdapter.subject(conversationId), Set.of(AgentRunKind.TURN))
                    .flatMap(lease -> starter.startClaimed(lease.fence()).map(started -> {
                        beans.getBean(TurnRunsAdapter.class)
                                .setWorkDeadline(
                                        lease,
                                        started.turn().getId(),
                                        started.llm().timeoutSeconds());
                        return started;
                    }));
        }));
    }

    /** Asks a question in the app and starts its turn. */
    public static ConversationTurn askAndStart(
            ApplicationContext beans, MeterRegistry metrics, long workspaceId, UUID conversationId, String question) {
        String requestId = UUID.randomUUID().toString();
        // A question goes on only for a person who has signed in and chosen an AI.
        beans.getBean(JdbcTemplate.class)
                .update(
                        "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now() WHERE ai_choice IS NULL"
                                + " AND id = (SELECT account_id FROM conversation WHERE id = ? AND workspace_id = ?)",
                        conversationId,
                        workspaceId);
        beans.getBean(ConversationTurnService.class)
                .submit(
                        workspaceId,
                        conversationId,
                        new ConversationTurnService.Question(
                                ConversationTurn.Surface.APP, question, requestId, null, null));
        ConversationTurn started = start(beans, admitting(beans, metrics), workspaceId, conversationId)
                .orElseThrow()
                .turn();
        if (!started.getRequestId().equals(requestId)) {
            throw new IllegalStateException("Another queued turn started first");
        }
        return started;
    }
}
