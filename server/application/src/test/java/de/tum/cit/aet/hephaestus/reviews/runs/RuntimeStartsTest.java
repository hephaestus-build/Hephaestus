package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.runtime.RestoreHold;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class RuntimeStartsTest {
    private static final ItemRef ITEM = new ItemRef(7, 9, new ItemKind("github.pull_request"), null);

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
                mock(Workspaces.class),
                authority,
                tx,
                mock(ReviewStart.class),
                evidence,
                client,
                outcomes,
                ReviewSwitchFixtures.on(),
                mock(RestoreHold.class),
                mock(RuntimeStartBody.class),
                Clock.systemUTC());
        var review = Review.builder().workspaceId(7).id(UUID.randomUUID()).build();
        var version = json.createObjectNode().put("blocked", "NO_EQUIVALENT");
        var run = new ReviewRun(7, review.getId(), version, json.createArrayNode(), null, Instant.EPOCH);
        var held = new RunAuthority.Locked(
                review, run, ITEM, Set.of(), List.of(), List.of(), Map.of(), Set.of(), _ -> false);
        when(tx.writeOfWorkspace(eq(7L), any())).thenAnswer(i -> {
            assertThat(OrganizationJobs.currentWorkspace()).contains(7L);
            return i.<Supplier<?>>getArgument(1).get();
        });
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
        var restore = mock(RestoreHold.class);
        when(restore.reviewStartTime()).thenReturn(Optional.of(Instant.EPOCH));
        var starts = new RuntimeStarts(
                runs,
                mock(Workspaces.class),
                authority,
                tx,
                mock(ReviewStart.class),
                mock(PinnedEvidence.class),
                client,
                outcomes,
                ReviewSwitchFixtures.on(),
                restore,
                mock(RuntimeStartBody.class),
                Clock.systemUTC());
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
                review,
                run,
                ITEM,
                Set.of(13L),
                List.of(),
                List.of(new ReviewTarget(run, 5, 6, 9, 13L, "AUTHOR")),
                Map.of(),
                Set.of(),
                Long.valueOf(13)::equals);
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

    /** The restore hold has its time from the database, so a server with another clock must not give the start. */
    @Test
    void shouldStartTheReviewAtTheTimeThatTheRestoreHoldGives() {
        var startsAt = Instant.parse("2026-12-31T10:00:00Z");
        var runs = mock(ReviewRunRepository.class);
        var authority = mock(RunAuthority.class);
        var tx = mock(ReviewRequestTransactions.class);
        var evidence = mock(PinnedEvidence.class);
        var client = mock(RuntimeClient.class);
        var outcomes = mock(RunOutcomes.class);
        var restore = mock(RestoreHold.class);
        var bodies = mock(RuntimeStartBody.class);
        var json = JsonMapper.builder().build();
        var permission = ReviewSwitchFixtures.on();
        var starts = new RuntimeStarts(
                runs,
                mock(Workspaces.class),
                authority,
                tx,
                mock(ReviewStart.class),
                evidence,
                client,
                outcomes,
                permission,
                restore,
                bodies,
                Clock.fixed(startsAt.plusSeconds(3600), ZoneOffset.UTC));
        var pin = json.readTree("""
                {"revision":"abc","work":"22","manifest":{"digest":"d","id":"00000000-0000-4000-8000-000000000001"}}
                """);
        var review = Review.builder()
                .workspaceId(7)
                .id(UUID.randomUUID())
                .itemId(22)
                .itemVersion("abc")
                .audience(ReviewAudience.OPERATIONAL)
                .status(ReviewStatus.QUEUED)
                .build();
        review.setRuntimePin(pin);
        var run =
                new ReviewRun(7, review.getId(), json.createObjectNode(), json.createArrayNode(), null, Instant.EPOCH);
        var held = new RunAuthority.Locked(
                review, run, ITEM, Set.of(), List.of(), List.of(), Map.of(), Set.of(), _ -> false);
        var reply = json.readTree("{\"ok\":true,\"value\":{\"state\":\"running\"}}");
        when(tx.maintenanceBarrierLifted()).thenReturn(true);
        when(tx.writeOfWorkspace(eq(7L), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(runs.rotate(eq(7L), eq(run.getRunId()), any())).thenReturn(1);
        when(authority.held(eq(7L), eq(run.getRunId()), any()))
                .thenAnswer(
                        i -> i.<Function<RunAuthority.Locked, ?>>getArgument(2).apply(held));
        when(client.status(eq(7L), eq(run.getRunId()), any(), anyLong(), any())).thenReturn(reply);
        when(client.start(eq(7L), any(), any(), anyLong(), any(), any())).thenReturn(reply);
        when(outcomes.reconcile(held, "running")).thenReturn(false, true);
        when(evidence.permits(any(), any(), any(), any())).thenReturn(true);
        when(bodies.of(held, pin)).thenReturn(json.createObjectNode());
        when(restore.reviewStartTime()).thenReturn(Optional.empty()).thenReturn(Optional.of(startsAt));
        starts.start(7, run.getRunId());
        assertThat(review.firstStartedAt())
                .as("a restore started after dispatch")
                .isNull();
        when(outcomes.reconcile(held, "running")).thenReturn(false, true);
        when(permission.hold()).thenReturn(false, true);
        starts.start(7, run.getRunId());
        assertThat(review.firstStartedAt())
                .as("an admin turned Reviews off after the start was proposed")
                .isNull();
        when(outcomes.reconcile(held, "running")).thenReturn(false, true);
        starts.start(7, run.getRunId());

        assertThat(review.firstStartedAt()).isEqualTo(startsAt);
    }

    @Test
    void shouldLeaveTheRunInTheQueueWhileTheSourceReadsItsReadersAgain() {
        var runs = mock(ReviewRunRepository.class);
        var authority = mock(RunAuthority.class);
        var tx = mock(ReviewRequestTransactions.class);
        var evidence = mock(PinnedEvidence.class);
        var outcomes = mock(RunOutcomes.class);
        var json = JsonMapper.builder().build();
        var starts = new RuntimeStarts(
                runs,
                mock(Workspaces.class),
                authority,
                tx,
                mock(ReviewStart.class),
                evidence,
                mock(RuntimeClient.class),
                outcomes,
                ReviewSwitchFixtures.on(),
                mock(RestoreHold.class),
                mock(RuntimeStartBody.class),
                Clock.systemUTC());
        var review = Review.builder()
                .workspaceId(7)
                .id(UUID.randomUUID())
                .itemId(22)
                .itemVersion("abc")
                .audience(ReviewAudience.OPERATIONAL)
                .status(ReviewStatus.QUEUED)
                .build();
        var run =
                new ReviewRun(7, review.getId(), json.createObjectNode(), json.createArrayNode(), null, Instant.EPOCH);
        var held = new RunAuthority.Locked(
                review, run, ITEM, Set.of(), List.of(), List.of(), Map.of(), Set.of(), _ -> false);
        when(tx.maintenanceBarrierLifted()).thenReturn(true);
        when(tx.writeOfWorkspace(eq(7L), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(runs.rotate(eq(7L), eq(run.getRunId()), any())).thenReturn(1);
        when(authority.held(eq(7L), eq(run.getRunId()), any()))
                .thenAnswer(
                        i -> i.<Function<RunAuthority.Locked, ?>>getArgument(2).apply(held));
        when(evidence.pin(any(), eq(review.getId()), eq(22L), eq("abc"))).thenThrow(new SecurityException());
        when(evidence.confirmsReaders(any(), eq(22L), eq("abc"))).thenReturn(true, false);

        assertThatThrownBy(() -> starts.start(7, run.getRunId())).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(outcomes);

        starts.start(7, run.getRunId());
        verify(outcomes).fail(7, run.getRunId(), "WITHHELD");
    }

    @Test
    void shouldLeaveTheQueueAloneDuringARestoreHoldAndReadItAfterTheRelease() {
        var workspaces = mock(Workspaces.class);
        var runs = mock(ReviewRunRepository.class);
        var tx = mock(ReviewRequestTransactions.class);
        var outcomes = mock(RunOutcomes.class);
        var restore = mock(RestoreHold.class);
        var starts = new RuntimeStarts(
                runs,
                workspaces,
                mock(RunAuthority.class),
                tx,
                mock(ReviewStart.class),
                mock(PinnedEvidence.class),
                mock(RuntimeClient.class),
                outcomes,
                ReviewSwitchFixtures.on(),
                restore,
                mock(RuntimeStartBody.class),
                Clock.systemUTC());
        when(workspaces.idsOfOrganization()).thenReturn(List.of(5L, 7L));
        when(tx.writeOfWorkspace(anyLong(), any())).thenAnswer(i -> {
            long workspace = i.getArgument(0);
            assertThat(OrganizationJobs.currentWorkspace()).contains(workspace);
            return i.<Supplier<?>>getArgument(1).get();
        });
        when(runs.pending(eq(5L), any())).thenThrow(new IllegalStateException("Workspace unavailable"));
        when(restore.isUp()).thenReturn(true, false);

        starts.dispatch();
        verifyNoInteractions(workspaces, runs, outcomes);

        starts.dispatch();
        verify(runs).pending(eq(5L), any());
        verify(runs).pending(eq(7L), any());
        assertThat(OrganizationJobs.currentWorkspace()).isEmpty();
    }

    @Test
    void reportsAnExhaustedStartAndStillVisitsTheNextRun() {
        var run = UUID.randomUUID();
        var runs = mock(ReviewRunRepository.class);
        var authority = mock(RunAuthority.class);
        var tx = mock(ReviewRequestTransactions.class);
        var outcomes = mock(RunOutcomes.class);
        var workspaces = mock(Workspaces.class);
        var starts = new RuntimeStarts(
                runs,
                workspaces,
                authority,
                tx,
                mock(ReviewStart.class),
                mock(PinnedEvidence.class),
                mock(RuntimeClient.class),
                outcomes,
                ReviewSwitchFixtures.on(),
                mock(RestoreHold.class),
                mock(RuntimeStartBody.class),
                Clock.systemUTC());
        when(tx.maintenanceBarrierLifted()).thenReturn(true);
        when(tx.writeOfWorkspace(eq(7L), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(runs.rotate(eq(7L), eq(run), any())).thenReturn(1);
        when(authority.held(eq(7L), eq(run), any())).thenThrow(new IllegalStateException("unavailable"));

        var next = UUID.randomUUID();
        when(workspaces.idsOfOrganization()).thenReturn(List.of(7L));
        when(runs.pending(eq(7L), any())).thenReturn(List.of(run, next));
        when(outcomes.fail(7, run, RunOutcomes.START_UNCONFIRMED)).thenReturn(true);
        try (var logged = new LogCapture(RuntimeStarts.class)) {
            starts.dispatch();
            assertThat(logged.events("runtime.start.refused"))
                    .singleElement()
                    .satisfies(event -> assertThat(event)
                            .containsEntry("runtime.run", run.toString())
                            .containsEntry("runtime.reason", "START_UNCONFIRMED")
                            .containsEntry("runtime.step", "transport"));
        }
        verify(runs).rotate(eq(7L), eq(next), any());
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
                mock(Workspaces.class),
                authority,
                tx,
                mock(ReviewStart.class),
                mock(PinnedEvidence.class),
                mock(RuntimeClient.class),
                outcomes,
                ReviewSwitchFixtures.on(),
                mock(RestoreHold.class),
                mock(RuntimeStartBody.class),
                Clock.systemUTC());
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

    @Test
    void theRunKnowsTheCorrectionsOfItsStartBody() {
        var run = new ReviewRun(
                7, UUID.randomUUID(), RuntimeProtocol.object(), RuntimeProtocol.object(), null, Instant.EPOCH);
        assertThat(run.toldCorrections()).isEmpty();
        var told = UUID.randomUUID();
        var body = RuntimeProtocol.object();
        body.putObject("questions").putArray("corrections").addObject().put("id", told.toString());
        run.prepare(body);
        assertThat(run.toldCorrections()).containsExactly(told);
    }

    @Test
    void theRunRefusesAnotherStartBodyAndFencesALateFirstStep() {
        var run = new ReviewRun(
                7, UUID.randomUUID(), RuntimeProtocol.object(), RuntimeProtocol.object(), null, Instant.EPOCH);
        var body = RuntimeProtocol.object().put("work", "3").put("revision", "b");
        var digest = RuntimeProtocol.digest(body);
        assertThat(run.admit(digest, false).path("accepted").booleanValue()).isFalse();
        run.prepare(body);
        run.prepare(RuntimeProtocol.object().put("revision", "b").put("work", "3"));
        assertThat(run.admit(digest, false).path("accepted").booleanValue()).isTrue();
        assertThat(run.admit(digest, true).path("accepted").booleanValue()).isFalse();
        assertThatThrownBy(() -> run.prepare(body.put("revision", "c"))).hasMessage("conflict");
        assertThatThrownBy(() -> run.admit("0".repeat(64), false)).hasMessage("conflict");
        run.record(1, "canceled", Instant.EPOCH);
        assertThat(run.admit(digest, false))
                .isEqualTo(RuntimeProtocol.object().put("accepted", false).put("outcome", "canceled"));
        assertThatThrownBy(() -> run.prepare(body)).hasMessage("stale");
    }
}
