package de.tum.cit.aet.hephaestus.mentor.integrations.slack.adapter;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.events.SlackChannelEvents;
import de.tum.cit.aet.hephaestus.mentor.runtime.ToolDisconnects;
import de.tum.cit.aet.hephaestus.reviews.spi.ConversationFeedbackErasure;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;

@Tag("unit")
class SlackParticipantRecoveryAdapterTest extends BaseUnitTest {
    private static final Instant ACTIVE = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant DECIDED = Instant.parse("2026-02-01T00:00:00Z");

    @Mock
    private SlackParticipantConsentRepository consents;

    @Mock
    private SlackChannelEvents channelEvents;

    @Mock
    private ApplicationEventPublisher events;

    @Mock
    private SlackMessageRepository messages;

    @Mock
    private SlackThreadRepository threads;

    @Mock
    private ConversationFeedbackErasure feedback;

    @Mock
    private AccountIdentityQuery accounts;

    @Mock
    private GitProviderRegistry providers;

    @Mock
    private AgentActions actions;

    @Mock
    private ConversationContextFence contextFence;

    @Mock
    private SlackChannelConsentEventRepository consentEvents;

    @Mock
    private ToolDisconnects mentors;

    @InjectMocks
    private SlackParticipantRecoveryAdapter adapter;

    @Test
    void shouldEndTheLooksWhenTheRestoreBroughtMessagesOfThePersonBack() {
        when(messages.deleteByWorkspaceIdAndSlackTeamIdAndAuthorSlackUserId(7L, "T1", "U1"))
                .thenReturn(1);
        when(consentEvents.findFirstActiveTime(7L)).thenReturn(Optional.of(ACTIVE));

        adapter.withdrawAgain(7L, "T1", "U1", DECIDED);

        verify(mentors).forgetLooks(7L, ACTIVE);
    }

    @Test
    void shouldEndNoLookWhenTheRestoreHoldsNoMessageOfThePerson() {
        adapter.withdrawAgain(7L, "T1", "U1", DECIDED);

        verifyNoInteractions(mentors);
    }
}
