package de.tum.cit.aet.hephaestus.work.chat.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OutlinePersonCopyScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentServers;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.DocumentHistory;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentor.slack.capture.SlackThreadsCaptureSource;
import de.tum.cit.aet.hephaestus.mentor.slack.capture.ThreadCaptureSource;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackPersonErasureService;
import de.tum.cit.aet.hephaestus.mentor.slack.item.ThreadItemSource;
import de.tum.cit.aet.hephaestus.mentor.slack.thread.SlackThreadProjector;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.reviews.spi.ConversationFeedbackErasure;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentContentSource;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.work.outline.OutlinePersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineDocumentProjector;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.identity.OutlinePersonSubjects;
import de.tum.cit.aet.hephaestus.work.outline.item.DocumentItemSource;
import jakarta.persistence.EntityManagerFactory;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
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
                .withBean(OutlineDocumentRepository.class, () -> mock(OutlineDocumentRepository.class))
                .withBean(DocumentServers.class, () -> mock(DocumentServers.class))
                .withBean(DocumentHistory.class, () -> mock(DocumentHistory.class))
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
                            .hasSingleBean(OutlinePersonCopyScope.class)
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
                        ThreadCaptureSource.class,
                        OutlineDocumentPermission.class,
                        OutlinePersonSourceIdentityContributor.class,
                        OutlinePersonSubjects.class,
                        SlackThreadsCaptureSource.class,
                        SlackPersonErasureService.class)
                .withPropertyValues(
                        "hephaestus.runtime.server.enabled=true",
                        "hephaestus.integration.slack.enabled=true",
                        "hephaestus.integration.outline.enabled=true")
                .withBean(ConnectionQueries.class, () -> mock(ConnectionQueries.class))
                .withBean(MessageTeams.class, () -> mock(MessageTeams.class))
                .withBean(MessageHistory.class, () -> mock(MessageHistory.class))
                .withBean(SlackThreadRepository.class, () -> mock(SlackThreadRepository.class))
                .withBean(SlackMessageRepository.class, () -> mock(SlackMessageRepository.class))
                .withBean(SlackThreadProjector.class, () -> mock(SlackThreadProjector.class))
                .withBean(OutlineDocumentRepository.class, () -> mock(OutlineDocumentRepository.class))
                .withBean(OutlineDocumentProjector.class, () -> mock(OutlineDocumentProjector.class))
                .withBean(AgentActions.class, () -> mock(AgentActions.class))
                .withBean(DocumentServers.class, () -> mock(DocumentServers.class))
                .withBean(DocumentHistory.class, () -> mock(DocumentHistory.class))
                .withBean(EntityManagerFactory.class, () -> mock(EntityManagerFactory.class))
                .withBean(GitProviderRegistry.class, () -> mock(GitProviderRegistry.class))
                .withBean(IdentityProviderLookup.class, () -> mock(IdentityProviderLookup.class))
                .withBean(People.class, () -> mock(People.class))
                .withBean(PersonIdentityResolver.class, () -> mock(PersonIdentityResolver.class))
                .withBean(Removals.class, () -> mock(Removals.class))
                .withBean(OutlineOriginPolicy.class, () -> new OutlineOriginPolicy(Set.of()))
                .withBean(ObjectMapper.class, JsonMapper::new)
                .withBean(
                        DocumentContentSource.class,
                        () -> new DocumentContentSource(JsonMapper.builder().build(), Clock.systemUTC()));
        runner.withBean(ConversationFeedbackErasure.class, () -> mock(ConversationFeedbackErasure.class))
                .withBean(ConversationContextFence.class, () -> mock(ConversationContextFence.class))
                .withBean(SlackConversationIdentityResolver.class, () -> mock(SlackConversationIdentityResolver.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(ThreadItemSource.class)
                            .hasSingleBean(DocumentItemSource.class)
                            .hasSingleBean(OutlineDocumentPermission.class)
                            .hasSingleBean(OutlinePersonSourceIdentityContributor.class)
                            .hasSingleBean(ThreadCaptureSource.class)
                            .hasSingleBean(SlackThreadsCaptureSource.class);
                    assertThat(context).hasSingleBean(SlackPersonErasureService.class);
                });
    }
}
