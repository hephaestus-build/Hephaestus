package de.tum.cit.aet.hephaestus.mentoring.feedback;

import java.util.LinkedHashMap;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackQueryRepository.Message;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.FeedbackCopyCountsDTO;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.ReviewFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackLocation;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.reviews.check.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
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
    private final OwnerScope owners;
    private final FeedbackQueryRepository queries;
    private final FeedbackBasisRead basis;
    private final ProductReferenceQuery references;
    private final Practices practices;
    private final ObjectMapper mapper;

    public long count(long workspaceId, FeedbackQueryFilter filter) {
        owners.keepWorkspaceJob(workspaceId);
        return queries.countMatching(workspaceId, parameter(workspaceId, filter));
    }

    /** @param byLocation whether to count by location, or else by the reason that staff read */
    public List<FeedbackQueryRepository.CountRow> counts(
            long workspaceId, FeedbackQueryFilter filter, boolean byLocation) {
        owners.keepWorkspaceJob(workspaceId);
        return byLocation ? queries.counts(workspaceId, parameter(workspaceId, filter)) : List.of();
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

    public Page<ReviewFeedbackDTO> list(
            long workspaceId, FeedbackQueryFilter filter, Pageable pageable, QuoteAccess access) {
        owners.keepWorkspaceJob(workspaceId);
        var request = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());
        var filterJson = parameter(workspaceId, filter);
        var page = PageableExecutionUtils.getPage(
                queries.page(workspaceId, filterJson, request),
                request,
                () -> queries.countMatching(workspaceId, filterJson));
        if (page.isEmpty()) return new PageImpl<>(List.of(), page.getPageable(), page.getTotalElements());
        var summaries = summaries(workspaceId, page.getContent(), access);
        return page.map(row -> Objects.requireNonNull(summaries.get(row.id())).summary());
    }

    record Detail(ReviewFeedbackDTO summary, FeedbackBasisRead.Snapshot snapshot) {}

    Message message(long ws, UUID id) {
        owners.keepWorkspaceJob(ws);
        return queries.message(ws, id).orElseThrow(() -> new EntityNotFoundException("Feedback", id.toString()));
    }

    Detail detail(long ws, UUID id, QuoteAccess access) {
        return Objects.requireNonNull(summaries(ws, List.of(message(ws, id)), access).get(id));
    }

    private Map<UUID, Detail> summaries(long ws, List<Message> rows, QuoteAccess access) {
        var items = references.items(ws, rows.stream().map(Message::itemId).distinct().toList());
        var persons = references.developers(ws, rows.stream().map(Message::person)
                .filter(Objects::nonNull).distinct().toList());
        var summaries = new LinkedHashMap<UUID, Detail>();
        for (var snapshot : basis.readAll(ws, rows, access).values()) {
            var row = snapshot.message();
            var body = snapshot.body();
            var summary = new ReviewFeedbackDTO(
                    row.id(), row.reviewId(), items.get(row.itemId()),
                    row.person() == null ? null : persons.get(row.person()),
                    FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, null, FeedbackLocation.valueOf(row.location()),
                    null, row.deliveredAt(), row.deliveredAt(),
                    body == null ? null : body.substring(0, Math.min(body.length(), PREVIEW_LENGTH)),
                    body != null && body.length() > PREVIEW_LENGTH, body == null && !row.withdrawn(), 1,
                    new FeedbackCopyCountsDTO(0, 0, row.withdrawn() ? 0 : 1, 0, 0, row.withdrawn() ? 1 : 0),
                    row.withdrawn());
            summaries.put(row.id(), new Detail(summary, snapshot));
        }
        return summaries;
    }
}
