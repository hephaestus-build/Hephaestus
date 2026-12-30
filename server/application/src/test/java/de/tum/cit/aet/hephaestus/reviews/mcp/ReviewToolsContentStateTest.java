package de.tum.cit.aet.hephaestus.reviews.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.McpWriteAccess;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewDetailQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCostDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewUsageDTO;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunEventDTO;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunHistory;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.json.JsonMapper;

/** The review tools say what a read does not show, so an empty practice list never reads as a review of nothing. */
@Tag("unit")
class ReviewToolsContentStateTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final long WORKSPACE = 10L;
    private static final long ACCOUNT = 20L;
    private static final Instant AT = Instant.parse("2026-11-29T10:00:00Z");

    @AfterEach
    void clearTheWorkspace() {
        WorkspaceContextHolder.clearContext();
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldContinueALargeRunEventPageAtTheSamePosition() {
        var access = mock(RunToolAccess.class);
        var history = mock(RunHistory.class);
        var reader = new RunHistory.Reader(WORKSPACE, ACCOUNT, null, () -> false);
        when(access.reader()).thenReturn(reader);
        var run = UUID.randomUUID();
        var event = new RunEventDTO(
                2,
                "expected",
                null,
                List.of("check"),
                null,
                null,
                null,
                null,
                null,
                null,
                Collections.nCopies(600, UUID.randomUUID().toString()),
                null,
                List.of(),
                null,
                null,
                List.of(),
                null);
        when(history.events(reader, run, "1", 50)).thenReturn(new CursorPageDTO<>(List.of(event), "2"));
        var tool = new ListRunEventsTool(history, access, JSON);
        var first = JSON.valueToTree(
                tool.call(Map.of("run", run.toString(), "after", "1")).structuredContent());
        var next = first.required("nextCursor").asString();
        var second = JSON.valueToTree(tool.call(Map.of("run", run.toString(), "after", "1", "cursor", next))
                .structuredContent());
        assertThat(second.required("json").asString()).isNotBlank();
        verify(history, times(2)).events(reader, run, "1", 50);
    }

    @Test
    void shouldGiveEachListedReviewItsContentState() {
        for (var state : ReviewContentState.values())
            assertThat(ListReviewsTool.row(JSON, summary(state)).get("contentState"))
                    .isEqualTo(state.name());
    }

    @Test
    void shouldGiveTheReviewItsContentStateAndNoPractices() {
        WorkspaceContextHolder.setContext(
                new WorkspaceContext(WORKSPACE, "workspace", "Workspace", null, null, Set.of()));
        var reviews = mock(ReviewDetailQueryService.class);
        var hidden = detail(summary(ReviewContentState.HIDDEN));
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("token")
                        .header("alg", "none")
                        .subject(Long.toString(ACCOUNT))
                        .build()));
        when(reviews.detailForRequester(WORKSPACE, hidden.id(), ACCOUNT)).thenReturn(hidden);
        var tool = new GetReviewTool(reviews, JSON, mock(McpWriteAccess.class));

        var result = (Map<?, ?>) Objects.requireNonNull(
                tool.call(Map.of("reviewId", hidden.id().toString())).structuredContent());

        assertThat(result.get("contentState")).isEqualTo("HIDDEN");
        assertThat(result.get("practices")).isEqualTo(List.of());
        assertThat(result.get("linkedIssueNotes")).isEqualTo(List.of());
    }

    /** A closed board review as the summaries build it: no practices and no outcome counts unless it is shown. */
    private static ReviewSummaryDTO summary(ReviewContentState state) {
        return new ReviewSummaryDTO(
                UUID.randomUUID(),
                state,
                ReviewKind.ITEM,
                new ItemRefDTO("9001", "design.board", null, null, ProviderReference.UNAVAILABLE),
                null,
                ReviewOrigin.REQUEST,
                ReviewStatus.COMPLETE,
                AT,
                AT.plusSeconds(60),
                null,
                null,
                null,
                AT,
                null,
                List.of(),
                null,
                ReviewFeedbackCountsDTO.NONE,
                null,
                1,
                0,
                null,
                null,
                ReviewVersionKind.SUBMITTED_VERSION,
                ReviewAudience.BOARD,
                List.of(),
                null);
    }

    private static ReviewDetailDTO detail(ReviewSummaryDTO s) {
        return new ReviewDetailDTO(
                s.id(),
                s.contentState(),
                s.kind(),
                s.item(),
                s.itemVersion(),
                s.origin(),
                s.status(),
                s.createdAt(),
                s.completedAt(),
                s.sealedAt(),
                s.startedBy(),
                null,
                s.batchId(),
                s.orderedAt(),
                s.stopReason(),
                s.practices(),
                s.results(),
                s.feedback(),
                s.feedbackAfterReview(),
                s.jobCount(),
                s.activeJobCount(),
                s.model(),
                null,
                new ReviewCostDTO(null, false, false),
                new ReviewUsageDTO(0, 0, 0, List.of()),
                null,
                s.progress(),
                s.versionKind(),
                s.audience(),
                s.coverage(),
                s.change(),
                new ReviewLiveDTO(s.status(), false, s.stopReason(), List.of(), null),
                List.of(),
                List.of(),
                List.of());
    }
}
