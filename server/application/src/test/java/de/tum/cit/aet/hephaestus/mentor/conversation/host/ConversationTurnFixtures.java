package de.tum.cit.aet.hephaestus.mentor.conversation.host;

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentor.context.WorkspaceContextBuilder;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextPathBuilder;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSearch;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnContextStore;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnContextLoads;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationAccess;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationClaims;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.testconfig.CurrentTest;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.spi.ContextLoader;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Clock;
import java.util.Objects;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Builds the gateway beans that the test context leaves out with its sandbox runtime. */
final class ConversationTurnFixtures {
    private ConversationTurnFixtures() {}

    static TurnContextLoads folder(ApplicationContext beans) {
        return new TurnContextLoads(
                beans.getBean(ConversationTurnAccess.class),
                beans.getBeanProvider(ContextLoader.class),
                beans.getBean(AgentRuns.class)::conversationDeadlineClock,
                beans.getBean(PersonDataCopyFence.class),
                beans.getBean(FabricLayout.class),
                beans.getBean(AgentRunAuthority.class));
    }

    /**
     * Turns whose writes wait for a person erasure of another test, which the server answers with a retry. A test that
     * runs alone gets the turns of the server, because only the test itself erases.
     */
    static ConversationTurns turns(ApplicationContext beans, AgentSandboxes sandboxes) {
        return turns(
                beans,
                sandboxes,
                CurrentTest.isIsolated() ? beans.getBean(PersonDataCopyFence.class) : waitingCopies(beans));
    }

    /**
     * The person-data copy fence of the instance, whose try waits. A write asks it before any row lock, so its wait
     * blocks no erasure.
     */
    static PersonDataCopyFence waitingCopies(ApplicationContext beans) {
        PersonDataCopyFence copies = beans.getBean(PersonDataCopyFence.class);
        PersonDataCopyFence waiting = mock(PersonDataCopyFence.class, delegatesTo(copies));
        doAnswer(call -> {
                    copies.holdForCapture();
                    return true;
                })
                .when(waiting)
                .tryHoldForCapture();
        return waiting;
    }

    static ConversationTurns turns(ApplicationContext beans, AgentSandboxes sandboxes, PersonDataCopyFence copies) {
        return new ConversationTurns(
                beans.getBean(ConversationTurnAccess.class),
                beans.getBean(ConversationAccess.class),
                beans.getBean(Removals.class),
                copies,
                beans.getBean(AgentRuns.class),
                beans.getBean(ConversationTurnService.class),
                sandboxes,
                beans.getBean(TransactionTemplate.class));
    }

    static ConversationTurnContexts contexts(ApplicationContext beans) {
        return contexts(beans, beans.getBean(AssessmentPort.class), beans.getBean(ConversationClaims.class));
    }

    static ConversationTurnContexts contexts(
            ApplicationContext beans, AssessmentPort results, ConversationClaims feedback) {
        return contexts(beans, results, feedback, folder(beans));
    }

    static ConversationTurnContexts contexts(ApplicationContext beans, TurnContextLoads folder) {
        return contexts(beans, beans.getBean(AssessmentPort.class), beans.getBean(ConversationClaims.class), folder);
    }

    private static ConversationTurnContexts contexts(
            ApplicationContext beans, AssessmentPort results, ConversationClaims feedback, TurnContextLoads folder) {
        return new ConversationTurnContexts(
                beans.getBean(ConversationContextPathBuilder.class),
                // Created through the factory, so its transaction proxy applies as on a worker.
                beans.getAutowireCapableBeanFactory().createBean(TurnSituation.class),
                beans.getBean(ConversationTurnContextStore.class),
                beans.getBean(ConversationSearch.class),
                beans.getBean(ConversationService.class),
                beans.getBean(WorkspaceContextBuilder.class),
                results,
                feedback,
                beans.getBean(ObjectMapper.class),
                beans.getBean(Clock.class),
                folder,
                beans.getBean(RunModelStarts.class));
    }

    /** Connects Slack to the workspace and links the developer's Slack account, as a verified direct message needs. */
    static void connectSlack(ApplicationContext beans, Workspace workspace, long account, String team) {
        var slack = new Connection(
                workspace.getId(), IntegrationKind.SLACK, new SlackConfig(team, "UHEPHAESTUS", null, "Slack", null));
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        beans.getBean(ConnectionRepository.class).saveAndFlush(slack);
        var providers = beans.getBean(IdentityProviderRepository.class);
        var provider = IdentityProviderFixtures.provider(providers, IdentityProviderType.SLACK, "https://slack.com");
        var identity = new Identity();
        identity.setAccount(
                beans.getBean(AccountRepository.class).findById(account).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderTeamId(team);
        identity.setProviderUserKey("UDEVELOPER");
        beans.getBean(IdentityRepository.class).saveAndFlush(identity);
        var conversations = beans.getBean(ConversationService.class);
        var main = conversations.findOrCreateMain(workspace.getId(), account);
        conversations.bindSlackIdentity(workspace.getId(), main.getId(), team, "UDEVELOPER", "D1");
    }
}
