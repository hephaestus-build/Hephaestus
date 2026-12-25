package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.privacy.PrivacyJobMetrics;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.reviews.adapter.EndedVersionRepository.ReviewedVersion;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobOutputs;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;

/** The sweeper of ended versions for tests, limited to the workspaces that a test works in. */
public final class OwnEndedVersionSweeper {

    private OwnEndedVersionSweeper() {}

    /**
     * The sweeper with metrics of its own. Its pages hold only the reviews of the workspaces that a test works in: the
     * sweeper of the application would also delete the results that a test beside this one still reads.
     */
    static EndedVersionResultSweeper of(Set<Long> workspaces, MeterRegistry registry, ApplicationContext beans) {
        var reviews = beans.getBean(EndedVersionRepository.class);
        var own = mock(EndedVersionRepository.class, delegatesTo(reviews));
        doAnswer(call -> ownPage(workspaces, reviews, call.getArgument(0), call.getArgument(1)))
                .when(own)
                .page(any(), anyInt());
        return new EndedVersionResultSweeper(
                own,
                beans.getBean(ResultRepository.class),
                beans.getBean(DerivedResultEraser.class),
                beans.getBean(ReviewCopies.class),
                beans.getBean(ConversationContextLocks.class),
                beans.getBean(ItemIndexService.class),
                beans.getBean(SubmittedVersions.class),
                beans.getBean(ReviewRuntimeQuery.class),
                beans.getBean(ReviewJobOutputs.class),
                new PrivacyJobMetrics(registry),
                beans.getBean(PlatformTransactionManager.class),
                beans.getBean(Clock.class));
    }

    private static List<ReviewedVersion> ownPage(
            Set<Long> workspaces, EndedVersionRepository reviews, UUID after, int limit) {
        var own = new ArrayList<ReviewedVersion>();
        List<ReviewedVersion> page;
        UUID cursor = after;
        do {
            page = reviews.page(cursor, limit);
            page.stream()
                    .filter(review -> workspaces.contains(review.getWorkspaceId()))
                    .forEach(own::add);
            if (!page.isEmpty()) cursor = page.getLast().getReviewId();
        } while (page.size() == limit && own.size() < limit);
        return own.size() > limit ? List.copyOf(own.subList(0, limit)) : own;
    }

    /** One run that deletes the results of ended versions of this workspace alone. */
    public static void sweep(long workspaceId, ApplicationContext beans) {
        of(Set.of(workspaceId), new SimpleMeterRegistry(), beans).sweepNow();
    }
}
