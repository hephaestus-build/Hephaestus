package de.tum.cit.aet.hephaestus.mentor.agent.conversation.host;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.mentor.agent.context.WorkspaceContextBuilder;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.sandbox.TurnContextLoads;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextPathBuilder;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnContextStore;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationAccess;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.ConversationClaims;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.work.integration.core.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ContextLoader;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Clock;
import java.util.Objects;
import java.util.Set;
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

    static ConversationTurns turns(ApplicationContext beans, AgentSandboxes sandboxes) {
        return new ConversationTurns(
                beans.getBean(ConversationTurnAccess.class),
                beans.getBean(ConversationAccess.class),
                beans.getBean(PersonDataWriteFence.class),
                beans.getBean(PersonDataCopyFence.class),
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
        TurnContextLoads folder = folder(beans);
        return new ConversationTurnContexts(
                beans.getBean(ConversationContextPathBuilder.class),
                // Created through the factory, so its transaction proxy applies as on a worker.
                beans.getAutowireCapableBeanFactory().createBean(TurnSituation.class),
                beans.getBean(ConversationTurnContextStore.class),
                beans.getBean(ConversationEntryService.class),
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
                workspace,
                IntegrationKind.SLACK,
                team,
                new ConnectionConfig.SlackConfig(team, "UHEPHAESTUS", null, "Slack", null, Set.of()));
        ConnectionFixtures.reachState(slack, IntegrationState.ACTIVE);
        beans.getBean(ConnectionRepository.class).saveAndFlush(slack);
        var providers = beans.getBean(IdentityProviderRepository.class);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        var identity = new Identity();
        identity.setAccount(
                beans.getBean(AccountRepository.class).findById(account).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setTeamKey(team);
        identity.setProviderUserKey("UDEVELOPER");
        beans.getBean(IdentityRepository.class).saveAndFlush(identity);
        var conversations = beans.getBean(ConversationService.class);
        var main = conversations.findOrCreateMain(workspace.getId(), account);
        conversations.bindSlackIdentity(workspace.getId(), main.getId(), team, "UDEVELOPER", "D1");
    }
}
