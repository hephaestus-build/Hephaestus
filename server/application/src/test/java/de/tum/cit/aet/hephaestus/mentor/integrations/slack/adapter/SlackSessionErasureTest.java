package de.tum.cit.aet.hephaestus.mentor.integrations.slack.adapter;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.mentor.runtime.ToolDisconnects;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

@Tag("unit")
class SlackSessionErasureTest extends BaseUnitTest {
    private static final Instant FIRST_READ = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private SlackChannelConsentEventRepository consentEvents;

    @Mock
    private ToolDisconnects mentors;

    @Mock
    private ConversationContextLocks context;

    @InjectMocks
    private SlackSessionErasure erasure;

    @Test
    void shouldEndTheMessagesOfTheTeamAndWhatASessionWroteAfterItCouldReadAChannel() {
        when(consentEvents.findFirstActiveTime(42L)).thenReturn(Optional.of(FIRST_READ));

        erasure.erase(new WorkspaceConnectionRef(IntegrationKind.SLACK, 42L, "T1", 7L));

        verify(mentors).forgetTool(42L, "T1");
        verify(mentors).forgetLooks(42L, FIRST_READ);
    }

    @Test
    void shouldEndOnlyTheAnswersAfterAReadWhenTheConnectionHasNoTeam() {
        when(consentEvents.findFirstActiveTime(42L)).thenReturn(Optional.of(FIRST_READ));

        erasure.erase(new WorkspaceConnectionRef(IntegrationKind.SLACK, 42L, null, 7L));

        verify(mentors).forgetLooks(42L, FIRST_READ);
        verifyNoMoreInteractions(mentors);
    }

    @Test
    void shouldTellNoSessionWithoutTheContextFence() {
        doThrow(new IllegalStateException()).when(context).requireExcluded(42L);
        var ref = new WorkspaceConnectionRef(IntegrationKind.SLACK, 42L, "T1", 7L);

        assertThatThrownBy(() -> erasure.erase(ref)).isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(mentors);
    }
}
