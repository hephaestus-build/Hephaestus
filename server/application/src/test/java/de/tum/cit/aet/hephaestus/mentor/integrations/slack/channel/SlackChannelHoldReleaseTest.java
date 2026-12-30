package de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel.SlackChannelConsentService.SlackChannelActivatedEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

class SlackChannelHoldReleaseTest extends BaseUnitTest {
    private static final long WORKSPACE = 42L;

    @Mock
    private AgentRuns runs;

    @InjectMocks
    private SlackChannelHoldRelease release;

    @Test
    void shouldReleasePausedReviewsOnlyWhenAChannelResumes() {
        release.onChannelResumed(new SlackChannelActivatedEvent(WORKSPACE, "C1", 51L, false));
        verifyNoInteractions(runs);

        release.onChannelResumed(new SlackChannelActivatedEvent(WORKSPACE, "C1", 51L, true));
        verify(runs).releaseHolds(WORKSPACE, AgentRunHold.SOURCE_PAUSED);
    }
}
