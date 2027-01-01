package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

/**
 * Single person firewall. Deterministic: locks the deny-if-opted-out / allow-if-absent rule that
 * {@link SlackIngestService} composes with the capability flag and the channel gate. The one authority both the
 * write-path and any later projector share, so an opted-out individual can never silently leak.
 */
class SlackParticipantConsentGateTest extends BaseUnitTest {

    @Mock
    private SlackParticipantConsentRepository participantConsentRepository;

    @Mock
    private GitProviderRegistry providers;

    @Mock
    private Removals removals;

    private SlackParticipantConsentGate gate;

    @BeforeEach
    void setUp() {
        gate = new SlackParticipantConsentGate(participantConsentRepository, providers, removals);
    }

    @Test
    void optedOutPerson_isDenied() {
        when(participantConsentRepository.blocksIngestion(7L, "T1", "U1")).thenReturn(true);

        assertThat(gate.ingestionAllowed(7L, "T1", "U1")).isFalse();
    }

    @Test
    void personWithNoOptOut_isAllowed() {
        when(participantConsentRepository.blocksIngestion(7L, "T1", "U1")).thenReturn(false);

        assertThat(gate.ingestionAllowed(7L, "T1", "U1")).isTrue();
    }

    @Test
    void erasedPerson_isDeniedEvenWithoutWorkspaceOptOut() {
        when(providers.findServerId("SLACK", "https://slack.com")).thenReturn(Optional.of(3L));
        when(removals.isRemoved(3L, "U1", "T1")).thenReturn(true);

        assertThat(gate.ingestionAllowed(7L, "T1", "U1")).isFalse();
        assertThat(gate.ingestionAllowed(7L, "T2", "U1")).isTrue();
    }
}
