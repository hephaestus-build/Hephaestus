package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCopyCountsDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.ReviewFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackLocation;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPersonDTO;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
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
import tools.jackson.databind.node.ObjectNode;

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
    private final Practices practices;
    private final ObjectMapper mapper;

    public long count(long workspaceId, FeedbackQueryFilter filter) {
        return queries.countMatching(workspaceId, parameter(workspaceId, filter));
    }

    List<PracticeFeedbackActivity> practices(long workspaceId, FeedbackQueryFilter filter) {
        var rows = queries.practices(workspaceId, parameter(workspaceId, filter));
        var facts = practices.practices(
                workspaceId,
                rows.stream()
                        .map(FeedbackQueryRepository.PracticeWeek::getPracticeId)
                        .collect(Collectors.toSet()));
        return rows.stream()
                .filter(row -> facts.containsKey(row.getPracticeId()))
                .map(row -> {
                    var practice = Objects.requireNonNull(facts.get(row.getPracticeId()));
                    return new PracticeFeedbackActivity(
                            practice.slug(),
                            Objects.requireNonNullElse(practice.current().title(), practice.slug()),
                            row.getWeek(),
                            row.getPieces(),
                            row.getWithheld(),
                            row.getDelivered(),
                            row.getMet(),
                            row.getNotMet());
                })
                .toList();
    }

    /** @param byLocation whether to count by location, or else by the reason that staff read */
    public List<FeedbackQueryRepository.CountRow> counts(
            long workspaceId, FeedbackQueryFilter filter, boolean byLocation) {
        return queries.counts(workspaceId, parameter(workspaceId, filter), byLocation);
    }

    /**
     * The filter as the queries read it. Practices finds the practices and groups that it names, and the queries
     * compare only the IDs in {@code practiceIds}. An empty list matches no feedback.
     */
    private String parameter(long workspaceId, FeedbackQueryFilter filter) {
        ObjectNode parameter = mapper.valueToTree(filter);
        if (filter.practiceSlug() != null || filter.groupSlug() != null) {
            var ids = parameter.putArray("practiceIds");
            practices
                    .bySlug(workspaceId, filter.practiceSlug(), filter.groupSlug())
                    .forEach(ids::add);
        }
        return mapper.writeValueAsString(parameter);
    }

    public Page<ReviewFeedbackDTO> list(long workspaceId, FeedbackQueryFilter filter, Pageable pageable) {
        var request = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());
        var filterJson = parameter(workspaceId, filter);
        var page = PageableExecutionUtils.getPage(
                queries.page(workspaceId, filterJson, request),
                request,
                () -> queries.countMatching(workspaceId, filterJson));
        if (page.isEmpty()) return new PageImpl<>(List.of(), page.getPageable(), page.getTotalElements());
        var ids = page.getContent().stream().map(Feedback::getId).toList();
        var locations = queries.locations(workspaceId, ids).stream()
                .collect(Collectors.toMap(
                        FeedbackQueryRepository.LocationRow::getId, FeedbackQueryRepository.LocationRow::getLocation));
        var facts = facts(workspaceId, page.getContent());
        return page.map(row -> summary(row, Objects.requireNonNull(locations.get(row.getId())), facts));
    }

    public ReviewFeedbackDTO summary(Feedback row, FeedbackLocation location) {
        return summary(row, location, facts(row.getWorkspaceId(), List.of(row)));
    }

    private Facts facts(long workspaceId, List<Feedback> feedback) {
        var ids = feedback.stream().map(Feedback::getId).toList();
        var copyFacts = copies.copyCounts(workspaceId, ids).stream()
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
     * Only feedback on the work names its developer, as the work itself does. No other staff read names a person (ADR 0125).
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
        String body = allowed ? row.getBody() : null;
        return new ReviewFeedbackDTO(
                id,
                row.getReviewId(),
                row.getItemId() == null ? null : facts.items().get(row.getItemId()),
                named(row) ? facts.developers().get(row.getDeveloperId()) : null,
                row.getDestination(),
                row.getState(),
                row.getStopReason(),
                location,
                row.getReplacesId(),
                row.getCreatedAt(),
                row.getDeliveredAt(),
                body == null ? null : body.substring(0, Math.min(body.length(), PREVIEW_LENGTH)),
                body != null && body.length() > PREVIEW_LENGTH,
                privateDestination || (!allowed && (row.getBody() != null || copies.bodyPresent())),
                selected.results().stream().anyMatch(ResultFacts::migratedHistory),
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
