package de.tum.cit.aet.hephaestus.practices.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.PrivacyJobMetrics;
import de.tum.cit.aet.hephaestus.core.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.practices.adapter.EndedVersionRepository.ReviewedVersion;
import de.tum.cit.aet.hephaestus.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;

class EndedVersionResultSweeperTest extends BaseUnitTest {
    private static final long WORKSPACE = 7L;

    private final EndedVersionRepository reviews = mock(EndedVersionRepository.class);
    private final DerivedResultEraser eraser = mock(DerivedResultEraser.class);
    private final SubmittedVersions versions = mock(SubmittedVersions.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Test
    void shouldDeleteNothingAndFailWhereNobodyCanSayWhetherAVersionEnded() {
        sweeper(null).sweepNow();

        verify(reviews, never()).page(any(), anyInt());
        verify(eraser, never()).erase(anyLong(), any());
        assertThat(runs("failure")).isOne();
        assertThat(runs("success")).isZero();
    }

    @Test
    void shouldSucceedWithoutAnyReviewOfSubmittedWork() {
        when(reviews.page(any(), anyInt())).thenReturn(List.of());

        sweeper(versions).sweepNow();

        assertThat(runs("success")).isOne();
    }

    @Test
    void shouldDeleteEveryOtherReviewAndStayIncompleteWhenACopyStillWaitsForCleanup() {
        var blocked = ended(review(1));
        var free = ended(review(2));
        states(blocked, free);
        when(eraser.erase(WORKSPACE, List.of(blocked.result())))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));
        when(eraser.erase(WORKSPACE, List.of(free.result()))).thenReturn(1);

        sweeper(versions).sweepNow();

        verify(eraser).erase(WORKSPACE, List.of(free.result()));
        assertThat(runs("incomplete")).isOne();
    }

    @Test
    void shouldDeleteEveryOtherReviewAndFailWhenOneDeletionBreaks() {
        var broken = ended(review(1));
        var free = ended(review(2));
        states(broken, free);
        when(eraser.erase(WORKSPACE, List.of(broken.result()))).thenThrow(new IllegalStateException());
        when(eraser.erase(WORKSPACE, List.of(free.result()))).thenReturn(1);

        sweeper(versions).sweepNow();

        verify(eraser).erase(WORKSPACE, List.of(free.result()));
        assertThat(runs("failure")).isOne();
    }

    private record Ended(ReviewedVersion row, SubmittedVersions.Ref ref, UUID result) {}

    private ReviewedVersion review(long item) {
        var row = mock(ReviewedVersion.class);
        when(row.getWorkspaceId()).thenReturn(WORKSPACE);
        when(row.getReviewId()).thenReturn(UUID.randomUUID());
        when(row.getItemId()).thenReturn(item);
        when(row.getTeamItemId()).thenReturn(item);
        when(row.getVersionKind()).thenReturn("SUBMITTED_VERSION");
        when(row.getItemVersion()).thenReturn(UUID.randomUUID().toString());
        return row;
    }

    private Ended ended(ReviewedVersion row) {
        UUID result = UUID.randomUUID();
        // Read from the row before a stubbing starts: Mockito counts a call on a mock inside one as part of it.
        UUID review = row.getReviewId();
        var ref = new SubmittedVersions.Ref(
                row.getItemId(), UUID.fromString(Objects.requireNonNull(row.getItemVersion())));
        when(reviews.lockReviewAndReusers(WORKSPACE, review)).thenReturn(List.of(review));
        when(reviews.hasUnfinishedJob(anyLong(), anyCollection())).thenReturn(false);
        when(reviews.resultIds(WORKSPACE, review)).thenReturn(List.of(result));
        return new Ended(row, ref, result);
    }

    private void states(Ended... ended) {
        when(reviews.page(any(), anyInt()))
                .thenReturn(Arrays.stream(ended).map(Ended::row).toList());
        Map<SubmittedVersions.Ref, SubmittedVersions.State> states =
                Arrays.stream(ended).collect(Collectors.toMap(Ended::ref, ignored -> SubmittedVersions.State.ENDED));
        when(versions.states(anyLong(), any())).thenReturn(states);
    }

    @SuppressWarnings("unchecked")
    private EndedVersionResultSweeper sweeper(@Nullable SubmittedVersions port) {
        ObjectProvider<SubmittedVersions> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(port);
        return new EndedVersionResultSweeper(
                reviews,
                mock(ResultRepository.class),
                eraser,
                mock(ItemIndexService.class),
                provider,
                new PrivacyJobMetrics(registry),
                mock(PlatformTransactionManager.class),
                Clock.systemUTC());
    }

    private double runs(String outcome) {
        return registry.get(CoreMetrics.PRIVACY_JOB_COMPLETED)
                .tag("job", "team_result_cleanup")
                .tag("outcome", outcome)
                .counter()
                .count();
    }
}
