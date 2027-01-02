package de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.adapter;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationCopies;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationFeedbackErasure;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelEvents;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackLooks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;

@Tag("unit")
class SlackParticipantRecoveryAdapterTest extends BaseUnitTest {
    private static final Instant ACTIVE = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant DECIDED = Instant.parse("2026-02-01T00:00:00Z");

    @Mock
    private SlackMessageRepository messages;

    @Mock
    private SlackChannelConsentEventRepository consentEvents;

    @Mock
    private ConversationCopies mentors;

    private SlackParticipantRecoveryAdapter adapter;

    @BeforeEach
    void createAdapter() {
        var providers = mock(GitProviderRegistry.class);
        when(providers.findServerId("SLACK", "https://slack.com")).thenReturn(Optional.of(3L));
        adapter = new SlackParticipantRecoveryAdapter(
                mock(SlackParticipantConsentRepository.class),
                mock(SlackChannelEvents.class),
                mock(ApplicationEventPublisher.class),
                messages,
                mock(SlackThreadRepository.class),
                mock(SlackChannelMembers.class),
                mock(ConversationFeedbackErasure.class),
                mock(AccountIdentityQuery.class),
                providers,
                mock(AgentActions.class),
                mock(ConversationContextLocks.class),
                new SlackLooks(consentEvents, mentors, messages));
    }

    @Test
    void shouldEndTheLooksWhenTheRestoreBroughtMessagesOfThePersonBack() {
        when(messages.deleteByWorkspaceIdAndSlackTeamIdAndAuthorSlackUserId(7L, "T1", "U1"))
                .thenReturn(1);
        when(consentEvents.findFirstActiveTime(7L)).thenReturn(Optional.of(ACTIVE));

        adapter.withdrawAgain(7L, "T1", "U1", DECIDED);

        verify(mentors).forgetLooks(7L, ACTIVE, Map.of());
    }

    @Test
    void shouldEndNoLookWhenTheRestoreHoldsNoMessageOfThePerson() {
        adapter.withdrawAgain(7L, "T1", "U1", DECIDED);

        verifyNoInteractions(mentors);
    }
}
