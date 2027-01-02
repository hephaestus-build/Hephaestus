package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationCopies;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
    private ConversationCopies conversations;

    @Mock
    private ConversationContextLocks context;

    @Mock
    private ItemIndexService items;

    @InjectMocks
    private SlackSessionErasure erasure;

    @Test
    void shouldEndTheMessagesOfTheTeamAndWhatASessionWroteAfterItCouldReadAChannel() {
        when(consentEvents.findFirstActiveTime(42L)).thenReturn(Optional.of(FIRST_READ));

        var ref = new WorkspaceConnectionRef(IntegrationKind.SLACK, 42L, "T1", 7L);
        when(items.imports(ref)).thenReturn(List.of(5L));

        erasure.erase(ref);

        verify(conversations).forgetTool(42L, 7L, "T1");
        verify(conversations).forgetLooks(42L, FIRST_READ, Map.of(5L, FIRST_READ));
    }

    @Test
    void shouldEndOnlyTheAnswersAfterAReadWhenTheConnectionHasNoTeam() {
        when(consentEvents.findFirstActiveTime(42L)).thenReturn(Optional.of(FIRST_READ));

        erasure.erase(new WorkspaceConnectionRef(IntegrationKind.SLACK, 42L, null, 7L));

        verify(conversations).forgetTool(42L, 7L, null);
        verify(conversations).forgetLooks(42L, FIRST_READ, Map.of());
        verifyNoMoreInteractions(conversations);
    }

    /** After a restore the sessions can be older than the database, which has no row of the connection left to erase. */
    @Test
    void shouldRepeatTheErasureWithItsTimeAndLeaveWhatALaterConnectionShowed() {
        var erasedAt = Instant.parse("2026-02-01T00:00:00Z");
        var ref = new WorkspaceConnectionRef(IntegrationKind.SLACK, 42L, "T1", 7L);
        when(consentEvents.findFirstActiveTime(42L))
                .thenReturn(Optional.of(FIRST_READ))
                .thenReturn(Optional.of(erasedAt));

        when(items.imports(ref)).thenReturn(List.of(5L));

        erasure.repeatOutside(ref, erasedAt);
        verify(conversations).forgetTool(42L, "T1", erasedAt);
        verify(conversations)
                .forgetLooks(42L, FIRST_READ, Instant.parse("2026-02-01T00:05:00Z"), Map.of(5L, FIRST_READ));

        erasure.repeatOutside(ref, erasedAt);
        verify(conversations, times(2)).forgetTool(42L, "T1", erasedAt);
        verifyNoMoreInteractions(conversations);
    }

    @Test
    void shouldTellNoSessionWithoutTheContextFence() {
        doThrow(new IllegalStateException()).when(context).requireExcluded(42L);
        var ref = new WorkspaceConnectionRef(IntegrationKind.SLACK, 42L, "T1", 7L);

        assertThatThrownBy(() -> erasure.erase(ref)).isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(conversations);
    }
}
