package de.tum.cit.aet.hephaestus.mentor.feedback.thread;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.ThreadResolutionWriter;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@Tag("unit")
class FeedbackThreadRestoreCheckTest {
    @ParameterizedTest
    @MethodSource("states")
    void shouldReadTheAskedStateWithoutWriting(
            IntegrationKind kind, @Nullable Boolean state, CheckResult.Decision expected) {
        var ask = new FeedbackThreadResolver.Payload(UUID.randomUUID(), 1);
        var copy = new CopyReceipt(UUID.randomUUID(), CopyDisposition.POSTED, "note", null, true, null, "thread");
        var feedback = Feedback.builder().build();
        var steps = mock(FeedbackThreadSteps.class);
        var targets = mock(FeedbackTargetResolver.class);
        var writer = mock(ThreadResolutionWriter.class);
        var target = new FeedbackTarget(
                new ItemRef(1L, 2L, new ItemKind("scm.pull_request"), 3L, null, null),
                new WorkspaceConnectionRef(kind, 1L, "https://example.test", 1L),
                new ItemVersion("v1", null));
        when(steps.checkPlan(1L, ask)).thenReturn(new FeedbackThreadSteps.Plan(feedback, copy, true));
        when(targets.resolveExisting(feedback)).thenReturn(target);
        when(writer.kind()).thenReturn(kind);
        when(writer.readResolved(target, copy)).thenReturn(state);

        var service = new FeedbackThreadResolutionService(steps, targets, List.of(writer));

        assertThat(service.check(1L, ask)).isEqualTo(expected);
        verify(steps).checkPlan(1L, ask);
        verify(targets).resolveExisting(feedback);
        verify(writer).kind();
        verify(writer).readResolved(target, copy);
        verifyNoMoreInteractions(steps, targets, writer);
    }

    private static Stream<Arguments> states() {
        return Stream.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB)
                .flatMap(kind -> Stream.of(
                        Arguments.of(kind, true, new CheckResult.Found(null)),
                        Arguments.of(kind, false, new CheckResult.Absent()),
                        Arguments.of(kind, null, new CheckResult.Unknown())));
    }
}
