package de.tum.cit.aet.hephaestus.practices.feedback.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.integration.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.integration.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.integration.core.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.integration.core.framework.ItemSourceRegistry;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.practices.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;

class FeedbackTargetResolverLegacySummaryTest extends BaseUnitTest {
    private final FeedbackTargetResolver resolver = new FeedbackTargetResolver(
            mock(FeedbackBasisRepository.class),
            mock(ReviewRepository.class),
            new ItemSourceRegistry(List.of()),
            new ItemDescriptorRegistry(
                    List.of(new IssueItemDescriptor(), new PullRequestItemDescriptor(), new ThreadItemDescriptor())));

    @Test
    void shouldTreatASummaryAsLegacyOnlyWhenTheItemKindTakesNoSummaryToday() {
        // GitHub and GitLab issues share one item kind, so the issue case covers both providers.
        assertThat(resolver.hasLegacySummaryCopies(ref(ScmItemEvents.ISSUE))).isTrue();
        assertThat(resolver.hasLegacySummaryCopies(ref(ScmItemEvents.PULL_REQUEST)))
                .isFalse();
        assertThat(resolver.hasLegacySummaryCopies(ref(ThreadEvents.THREAD))).isTrue();
    }

    private static ItemRef ref(ItemKind kind) {
        return new ItemRef(1L, 2L, kind, 3L, null, null);
    }
}
