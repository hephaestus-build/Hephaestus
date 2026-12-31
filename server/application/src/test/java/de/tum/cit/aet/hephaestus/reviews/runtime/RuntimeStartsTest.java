package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStop;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.practices.version.RuntimePackages;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.testconfig.EmergencyStops;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class RuntimeStartsTest {
    @Test
    void shouldPreserveTheConversionRefusalAfterMaintenanceWithoutCapturingEvidenceOrStartingARun() {
        var runs = mock(ReviewRunRepository.class);
        var authority = mock(RunAuthority.class);
        var tx = mock(ReviewRequestTransactions.class);
        var evidence = mock(PinnedEvidence.class);
        var client = mock(RuntimeClient.class);
        var outcomes = mock(RunOutcomes.class);
        var json = JsonMapper.builder().build();
        var starts = new RuntimeStarts(
                runs,
                mock(ReviewRepository.class),
                authority,
                tx,
                mock(RuntimePackages.class),
                mock(ReviewStart.class),
                evidence,
                client,
                outcomes,
                EmergencyStops.off(),
                mock(KnownWork.class),
                Clock.systemUTC(),
                json);
        var review = Review.builder().workspaceId(7).id(UUID.randomUUID()).build();
        var version = json.createObjectNode().put("blocked", "NO_EQUIVALENT");
        var run = new ReviewRun(7, review.getId(), version, json.createArrayNode(), null, Instant.EPOCH);
        var held = new RunAuthority.Locked(review, run, List.of(), Map.of(), Set.of(), Set.of());
        when(tx.writeOfWorkspace(eq(7L), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(runs.rotate(eq(7L), eq(run.getRunId()), any())).thenReturn(1);
        when(authority.held(eq(7L), eq(run.getRunId()), any()))
                .thenAnswer(
                        i -> i.<Function<RunAuthority.Locked, ?>>getArgument(2).apply(held));

        when(tx.maintenanceBarrierLifted()).thenReturn(false, true);
        starts.start(7, run.getRunId());
        verifyNoInteractions(runs, authority, outcomes, evidence, client);

        starts.start(7, run.getRunId());

        verify(outcomes).fail(7, run.getRunId(), "NO_EQUIVALENT");
        verifyNoInteractions(evidence, client);
    }

    /** The review started with another run, or the answer to its start was lost, and then an admin hid the person. */
    @Test
    void shouldNotStartARunThatCouldStoreNothingAlsoWhenItsReviewHasStarted() {
        var runs = mock(ReviewRunRepository.class);
        var authority = mock(RunAuthority.class);
        var tx = mock(ReviewRequestTransactions.class);
        var client = mock(RuntimeClient.class);
        var outcomes = mock(RunOutcomes.class);
        var json = JsonMapper.builder().build();
        var starts = new RuntimeStarts(
                runs,
                mock(ReviewRepository.class),
                authority,
                tx,
                mock(RuntimePackages.class),
                mock(ReviewStart.class),
                mock(PinnedEvidence.class),
                client,
                outcomes,
                EmergencyStops.off(),
                mock(KnownWork.class),
                Clock.systemUTC(),
                json);
        var review = Review.builder()
                .workspaceId(7)
                .id(UUID.randomUUID())
                .itemId(9)
                .itemVersion("r1")
                .audience(ReviewAudience.PERSONAL)
                .build();
        review.start(Instant.EPOCH);
        review.setRuntimePin(json.readTree("""
                {"revision":"r1","work":"9","manifest":{"digest":"d","id":"00000000-0000-0000-0000-000000000001"}}
                """));
        var run =
                new ReviewRun(7, review.getId(), json.createObjectNode(), json.createArrayNode(), null, Instant.EPOCH);
        var held = new RunAuthority.Locked(
                review, run, List.of(new ReviewTarget(run, 5, 6, 9, 13L, "AUTHOR")), Map.of(), Set.of(), Set.of(13L));
        when(tx.maintenanceBarrierLifted()).thenReturn(true);
        when(tx.writeOfWorkspace(eq(7L), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(runs.rotate(eq(7L), eq(run.getRunId()), any())).thenReturn(1);
        when(authority.held(eq(7L), eq(run.getRunId()), any()))
                .thenAnswer(
                        i -> i.<Function<RunAuthority.Locked, ?>>getArgument(2).apply(held));
        when(client.status(anyLong(), any(), any(), anyLong(), any()))
                .thenReturn(json.readTree("{\"ok\":true,\"value\":{\"state\":\"absent\"}}"));

        try (var logged = new LogCapture(RuntimeStarts.class)) {
            starts.start(7, run.getRunId());
            assertThat(logged.events("runtime.start.refused"))
                    .singleElement()
                    .satisfies(event -> assertThat(event).containsEntry("runtime.step", "start"));
        }

        verify(outcomes).fail(7, run.getRunId(), "WITHHELD");
        verify(client, never()).start(anyLong(), any(), any(), anyLong(), any(), any());
    }

    @Test
    void shouldLogTheReasonWhenARunEndsBeforeTheEngineStartsIt() {
        var run = UUID.randomUUID();
        var runs = mock(ReviewRunRepository.class);
        var authority = mock(RunAuthority.class);
        var tx = mock(ReviewRequestTransactions.class);
        var outcomes = mock(RunOutcomes.class);
        var starts = new RuntimeStarts(
                runs,
                mock(ReviewRepository.class),
                authority,
                tx,
                mock(RuntimePackages.class),
                mock(ReviewStart.class),
                mock(PinnedEvidence.class),
                mock(RuntimeClient.class),
                outcomes,
                mock(EmergencyStop.class),
                mock(KnownWork.class),
                Clock.systemUTC(),
                JsonMapper.builder().build());
        when(tx.maintenanceBarrierLifted()).thenReturn(true);
        when(tx.writeOfWorkspace(eq(7L), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(runs.rotate(eq(7L), eq(run), any())).thenReturn(1);
        when(authority.held(eq(7L), eq(run), any())).thenThrow(new IllegalArgumentException("denied"));

        try (var logged = new LogCapture(RuntimeStarts.class)) {
            starts.start(7, run);
            assertThat(logged.events("runtime.start.refused"))
                    .singleElement()
                    .satisfies(event -> assertThat(event)
                            .containsEntry("runtime.run", run.toString())
                            .containsEntry("runtime.reason", "WITHHELD")
                            .containsEntry("runtime.step", "access"));
        }

        verify(outcomes).fail(7, run, "WITHHELD");
    }
}
