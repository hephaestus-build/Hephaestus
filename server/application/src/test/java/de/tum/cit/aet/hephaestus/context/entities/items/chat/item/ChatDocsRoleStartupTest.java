package de.tum.cit.aet.hephaestus.context.entities.items.chat.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.OutlinePersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.identity.OutlinePersonSubjects;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.DocumentItemSource;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackLooks;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackPersonErasureService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.item.ThreadItemSource;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread.SlackThreadProjector;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.ConversationFeedbackErasure;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.persistence.EntityManagerFactory;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class ChatDocsRoleStartupTest extends BaseUnitTest {

    @Test
    void shouldPublishCaptureAndErasureWhenTheServerRoleStarts() {
        verifyCaptureRole();
    }

    @Test
    void shouldRetainPrivacyAttributionWhenOutlineCaptureIsDisabled() {
        new ApplicationContextRunner()
                .withUserConfiguration(
                        OutlinePersonSourceIdentityContributor.class,
                        OutlinePersonSubjects.class,
                        OutlineDocumentPermission.class,
                        DocumentItemSource.class)
                .withPropertyValues(
                        "hephaestus.runtime.server.enabled=true", "hephaestus.integration.outline.enabled=false")
                .withBean(OwnerScope.class, () -> mock(OwnerScope.class))
                .withBean(OutlineDocumentRepository.class, () -> mock(OutlineDocumentRepository.class))
                .withBean(Outline.class, () -> mock(Outline.class))
                .withBean(EntityManagerFactory.class, () -> mock(EntityManagerFactory.class))
                .withBean(GitProviderRegistry.class, () -> mock(GitProviderRegistry.class))
                .withBean(IdentityProviderLookup.class, () -> mock(IdentityProviderLookup.class))
                .withBean(People.class, () -> mock(People.class))
                .withBean(PersonIdentityResolver.class, () -> mock(PersonIdentityResolver.class))
                .withBean(Removals.class, () -> mock(Removals.class))
                .withBean(OutlineOriginPolicy.class, () -> new OutlineOriginPolicy(Set.of()))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(OutlinePersonSourceIdentityContributor.class)
                            .hasSingleBean(OutlineDocumentPermission.class)
                            .doesNotHaveBean(DocumentItemSource.class);
                });
    }

    private static void verifyCaptureRole() {
        var runner = new ApplicationContextRunner()
                .withUserConfiguration(
                        ThreadItemDescriptor.class,
                        DocumentItemDescriptor.class,
                        ThreadItemSource.class,
                        DocumentItemSource.class,
                        OutlineDocumentPermission.class,
                        OutlinePersonSourceIdentityContributor.class,
                        OutlinePersonSubjects.class,
                        SlackPersonErasureService.class)
                .withPropertyValues(
                        "hephaestus.runtime.server.enabled=true",
                        "hephaestus.integration.slack.enabled=true",
                        "hephaestus.integration.outline.enabled=true")
                .withBean(MessageTeams.class, () -> mock(MessageTeams.class))
                .withBean(MessageHistory.class, () -> mock(MessageHistory.class))
                .withBean(SlackThreadRepository.class, () -> mock(SlackThreadRepository.class))
                .withBean(SlackMessageRepository.class, () -> mock(SlackMessageRepository.class))
                .withBean(
                        SlackChannelConsentEventRepository.class, () -> mock(SlackChannelConsentEventRepository.class))
                .withBean(ToolDisconnects.class, () -> mock(ToolDisconnects.class))
                .withBean(SlackThreadProjector.class, () -> mock(SlackThreadProjector.class))
                .withBean(ChannelReaders.class, () -> mock(ChannelReaders.class))
                .withBean(TransactionOperations.class, TransactionOperations::withoutTransaction)
                .withBean(OwnerScope.class, () -> mock(OwnerScope.class))
                .withBean(OutlineDocumentRepository.class, () -> mock(OutlineDocumentRepository.class))
                .withBean(AgentActions.class, () -> mock(AgentActions.class))
                .withBean(Outline.class, () -> mock(Outline.class))
                .withBean(EntityManagerFactory.class, () -> mock(EntityManagerFactory.class))
                .withBean(GitProviderRegistry.class, () -> mock(GitProviderRegistry.class))
                .withBean(IdentityProviderLookup.class, () -> mock(IdentityProviderLookup.class))
                .withBean(People.class, () -> mock(People.class))
                .withBean(PersonIdentityResolver.class, () -> mock(PersonIdentityResolver.class))
                .withBean(Removals.class, () -> mock(Removals.class))
                .withBean(OutlineOriginPolicy.class, () -> new OutlineOriginPolicy(Set.of()))
                .withBean(ObjectMapper.class, JsonMapper::new);
        runner.withBean(ConversationFeedbackErasure.class, () -> mock(ConversationFeedbackErasure.class))
                .withBean(ConversationContextFence.class, () -> mock(ConversationContextFence.class))
                .withBean(SlackConversationIdentityResolver.class, () -> mock(SlackConversationIdentityResolver.class))
                .withBean(SlackLooks.class, () -> mock(SlackLooks.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(ThreadItemSource.class)
                            .hasSingleBean(DocumentItemSource.class)
                            .hasSingleBean(OutlineDocumentPermission.class)
                            .hasSingleBean(OutlinePersonSourceIdentityContributor.class);
                    assertThat(context).hasSingleBean(SlackPersonErasureService.class);
                });
    }
}
