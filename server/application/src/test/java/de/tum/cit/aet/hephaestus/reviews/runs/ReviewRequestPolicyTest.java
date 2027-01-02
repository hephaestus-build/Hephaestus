package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.requests.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class ReviewRequestPolicyTest {
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final PracticeReviewProperties properties = mock(PracticeReviewProperties.class);
    private final MembershipReviewSelection selection = mock(MembershipReviewSelection.class);
    private final ReviewGate gate = new ReviewGate(
            mock(ReviewPracticeQueries.class),
            mock(ItemDescriptorRegistry.class),
            mock(IntegrationManifestRegistry.class),
            new JsonMapper(),
            ReviewSwitchFixtures.on());
    private final ReviewRequestPolicy policy = new ReviewRequestPolicy(
            reviews, properties, selection, Clock.fixed(Instant.parse("2026-10-16T12:00:00Z"), ZoneOffset.UTC), gate);
    private final Workspace workspace = new Workspace();

    @BeforeEach
    void setUp() {
        workspace.setId(1L);
        workspace.resume();
        workspace.getFeatures().setPracticesEnabled(true);
    }

    @Test
    void shouldRefuseDisabledRequestsBeforeConsentAndQuotaChecks() {
        workspace.getFeatures().setPracticeReviewRequestEnabled(false);
        assertThat(policy.refusal(WorkspacePortFixtures.reviewWorkspace(workspace), 2, 3, false))
                .contains(ReviewRequestReason.GATE_WITHHELD);
        verifyNoInteractions(selection, reviews);
    }

    /** The member can be in the people scope, so only their own AI choice is left as the cause. */
    @Test
    void shouldKeepConsentRequiredWhenRequestsAreEnabled() {
        when(selection.selectableAccountIds(1, List.of(3L))).thenReturn(Set.of(3L));
        assertThat(policy.refusal(WorkspacePortFixtures.reviewWorkspace(workspace), 2, 3, false))
                .contains(ReviewRequestReason.MEMBER_AI_DECLINED);
        verifyNoInteractions(reviews);
    }

    @Test
    void shouldNameTheMissingLinkAndNoAiChoiceWhenThePersonWhoAsksHasNoLinkedAccount() {
        when(selection.unlinked(1, 3)).thenReturn(true);
        assertThat(policy.refusal(WorkspacePortFixtures.reviewWorkspace(workspace), 2, 3, false))
                .contains(ReviewRequestReason.REQUESTER_UNLINKED);
        verifyNoInteractions(reviews);
    }

    @Test
    void shouldNameNoAiChoiceWhenTheMemberIsOutsideThePeopleScope() {
        assertThat(policy.refusal(WorkspacePortFixtures.reviewWorkspace(workspace), 2, 3, false))
                .contains(ReviewRequestReason.OUT_OF_REVIEW_SCOPE);
        verifyNoInteractions(reviews);
    }

    @Test
    void shouldKeepTheRequesterQuota() {
        when(selection.eligibleAccountIds(1, List.of(3L))).thenReturn(Set.of(3L));
        when(properties.maxRequestsPerRequesterPerHour()).thenReturn(1);
        when(reviews.countByWorkspaceIdAndRequestedByIdAndOriginAndCreatedAtGreaterThanEqual(
                        anyLong(), anyLong(), any(ReviewOrigin.class), any(Instant.class)))
                .thenReturn(1L);
        assertThat(policy.refusal(WorkspacePortFixtures.reviewWorkspace(workspace), 2, 3, false))
                .contains(ReviewRequestReason.REQUESTER_QUOTA_EXHAUSTED);
    }

    @Test
    void shouldKeepTheItemCooldown() {
        when(selection.eligibleAccountIds(1, List.of(3L))).thenReturn(Set.of(3L));
        when(reviews.existsRequestSince(1L, 2L, Instant.parse("2026-10-16T11:45:00Z")))
                .thenReturn(true);
        assertThat(policy.refusal(WorkspacePortFixtures.reviewWorkspace(workspace), 2, 3, false))
                .contains(ReviewRequestReason.REQUEST_COOLDOWN_ACTIVE);
        assertThat(policy.refusal(WorkspacePortFixtures.reviewWorkspace(workspace), 2, 3, true))
                .as("a question asks for something new")
                .isEmpty();
    }

    @Test
    void shouldKeepConcurrentDuplicateProtectionAndAllowAnEligibleRequest() {
        when(selection.eligibleAccountIds(1, List.of(3L))).thenReturn(Set.of(3L));
        assertThat(policy.refusal(WorkspacePortFixtures.reviewWorkspace(workspace), 2, 3, false))
                .isEmpty();
        when(reviews.existsByWorkspaceIdAndItemIdAndStatusInAndKindNot(
                        1, 2, List.of(ReviewStatus.QUEUED, ReviewStatus.RUNNING), ReviewKind.TRIAL))
                .thenReturn(true);
        assertThat(policy.refusal(WorkspacePortFixtures.reviewWorkspace(workspace), 2, 3, false))
                .contains(ReviewRequestReason.CONCURRENT_DUPLICATE);
    }
}
