package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.dto.FeedbackCopyCountsDTO;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.dto.ReviewFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackLocation;
import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamContent;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewPersonDTO;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FeedbackListReadQuery {
    private static final int PREVIEW_LENGTH = 240;
    private static final CopyFacts NO_COPIES = new CopyFacts(new FeedbackCopyCountsDTO(0, 0, 0, 0, 0, 0), false);
    private final FeedbackQueryRepository queries;
    private final FeedbackBasisRead basis;
    private final ProductReferenceQuery references;
    private final FeedbackCopyRepository copies;
    private final FeedbackVisibilityService visibility;
    private final ObjectMapper mapper;

    public long count(long workspaceId, FeedbackQueryFilter filter, TeamContent content) {
        return queries.countMatching(
                workspaceId,
                mapper.writeValueAsString(filter),
                content.teamsParameter(),
                content.endedReviewsParameter());
    }

    /**
     * The {@code :readableTeams} parameter uses {@code TeamReaders.parameter} to name the teams whose feedback the
     * reader may read. The {@code :endedReviews} parameter excludes feedback that rests on a review of an ended
     * submitted version. Both come from {@code content}.
     */
    public Page<ReviewFeedbackDTO> list(
            long workspaceId, FeedbackQueryFilter filter, Pageable pageable, TeamContent content) {
        var request = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());
        var filterJson = mapper.writeValueAsString(filter);
        var teams = content.teamsParameter();
        var ended = content.endedReviewsParameter();
        var page = PageableExecutionUtils.getPage(
                queries.page(workspaceId, filterJson, teams, ended, request),
                request,
                () -> queries.countMatching(workspaceId, filterJson, teams, ended));
        if (page.isEmpty()) return new PageImpl<>(List.of(), page.getPageable(), page.getTotalElements());
        var ids = page.getContent().stream().map(Feedback::getId).toList();
        var locations =
                queries.locations(workspaceId, ids, content.teamsParameter(), content.endedReviewsParameter()).stream()
                        .collect(Collectors.toMap(
                                FeedbackQueryRepository.LocationRow::getId,
                                FeedbackQueryRepository.LocationRow::getLocation));
        var facts = facts(workspaceId, page.getContent());
        return page.map(row -> summary(row, Objects.requireNonNull(locations.get(row.getId())), facts));
    }

    public ReviewFeedbackDTO summary(Feedback row, FeedbackLocation location) {
        return summary(row, location, facts(row.getWorkspaceId(), List.of(row)));
    }

    private Facts facts(long workspaceId, List<Feedback> feedback) {
        var ids = feedback.stream().map(Feedback::getId).toList();
        var copyFacts = copies.copyCounts(workspaceId, ids, StaffStopReasons.NOT_SENT_AGAIN).stream()
                .collect(Collectors.groupingBy(
                        FeedbackCopyRepository.CopyCount::feedbackId,
                        Collectors.collectingAndThen(Collectors.toList(), FeedbackListReadQuery::copyFacts)));
        return new Facts(
                references.items(
                        workspaceId,
                        feedback.stream()
                                .map(Feedback::getItemId)
                                .filter(Objects::nonNull)
                                .distinct()
                                .toList()),
                references.developers(
                        workspaceId,
                        feedback.stream()
                                .filter(FeedbackListReadQuery::named)
                                .map(Feedback::getDeveloperId)
                                .distinct()
                                .toList()),
                basis.readAll(workspaceId, ids),
                copyFacts,
                visibility.withdrawnAt(workspaceId, ids).keySet());
    }

    /**
     * Only feedback on the work names its developer, as the work itself does, and approving it authorizes a comment to
     * them. No other staff read names a person (ADR 0125).
     */
    private static boolean named(Feedback row) {
        return row.getDestination() == FeedbackDestination.ON_WORK;
    }

    private static CopyFacts copyFacts(List<FeedbackCopyRepository.CopyCount> rows) {
        var counts = new EnumMap<FeedbackCopyState, Integer>(FeedbackCopyState.class);
        rows.forEach(row -> counts.put(row.state(), Math.toIntExact(row.count())));
        return new CopyFacts(
                new FeedbackCopyCountsDTO(
                        counts.getOrDefault(FeedbackCopyState.PLANNED, 0),
                        counts.getOrDefault(FeedbackCopyState.WRITE_STARTED, 0),
                        counts.getOrDefault(FeedbackCopyState.POSTED, 0),
                        counts.getOrDefault(FeedbackCopyState.FAILED, 0),
                        counts.getOrDefault(FeedbackCopyState.WITHHELD, 0),
                        counts.getOrDefault(FeedbackCopyState.RETRACTED, 0)),
                rows.stream().anyMatch(row -> row.bodyCount() > 0));
    }

    private static ReviewFeedbackDTO summary(Feedback row, FeedbackLocation location, Facts facts) {
        var id = row.getId();
        var selected = Objects.requireNonNull(facts.basis().get(id));
        var copies = facts.copies().getOrDefault(id, NO_COPIES);
        boolean privateDestination = row.getDestination() != FeedbackDestination.ON_WORK;
        boolean allowed = !privateDestination && selected.readable();
        boolean folded = StaffStopReasons.folded(row.getStopReason());
        String body = allowed && !folded ? row.getBody() : null;
        return new ReviewFeedbackDTO(
                id,
                row.getReviewId(),
                row.getItemId() == null ? null : facts.items().get(row.getItemId()),
                named(row) ? facts.developers().get(row.getDeveloperId()) : null,
                row.getDestination(),
                row.getState(),
                StaffStopReasons.shown(row.getStopReason()),
                location,
                row.getReplacesId(),
                row.getCreatedAt(),
                row.getDeliveredAt(),
                body == null ? null : body.substring(0, Math.min(body.length(), PREVIEW_LENGTH)),
                body != null && body.length() > PREVIEW_LENGTH,
                privateDestination || (!allowed && !folded && (row.getBody() != null || copies.bodyPresent())),
                Result.includesEarlierReviews(selected.results()),
                (int) selected.edges().stream()
                        .map(FeedbackBasisRepository.ReadRow::resultId)
                        .distinct()
                        .count(),
                copies.counts(),
                facts.withdrawn().contains(id));
    }

    private record CopyFacts(FeedbackCopyCountsDTO counts, boolean bodyPresent) {}

    private record Facts(
            Map<Long, ItemRefDTO> items,
            Map<Long, ReviewPersonDTO> developers,
            Map<UUID, FeedbackBasisRead.Snapshot> basis,
            Map<UUID, CopyFacts> copies,
            Set<UUID> withdrawn) {}
}
