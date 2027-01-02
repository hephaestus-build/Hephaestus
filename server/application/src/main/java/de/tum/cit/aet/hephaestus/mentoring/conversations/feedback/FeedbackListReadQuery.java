package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.learning.contract.Practices;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackQueryRepository.Message;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackCopyCountsDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.ReviewFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackLocation;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPersonDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductReferenceQuery;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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

    public Page<ReviewFeedbackDTO> list(long workspaceId, FeedbackQueryFilter filter, Pageable pageable) {
        owners.keepWorkspaceJob(workspaceId);
        var request = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());
        var filterJson = parameter(workspaceId, filter);
        var page = PageableExecutionUtils.getPage(
                queries.page(workspaceId, filterJson, request),
                request,
                () -> queries.countMatching(workspaceId, filterJson));
        if (page.isEmpty()) return new PageImpl<>(List.of(), page.getPageable(), page.getTotalElements());
        // The list shows receipts. Only opening a comment asks its provider for the current text.
        var refs = references(workspaceId, page.getContent());
        return page.map(row -> refs.summary(row, null));
    }

    record Detail(ReviewFeedbackDTO summary, FeedbackBasisRead.Snapshot snapshot) {}

    public Message message(long ws, UUID id) {
        owners.keepWorkspaceJob(ws);
        return queries.message(ws, id).orElseThrow(() -> new EntityNotFoundException("Feedback", id.toString()));
    }

    public Detail detail(long ws, UUID id, QuoteAccess access) {
        var rows = List.of(message(ws, id));
        var snapshot = Objects.requireNonNull(basis.readAll(ws, rows, access).get(id));
        return new Detail(references(ws, rows).summary(snapshot.message(), snapshot.body()), snapshot);
    }

    private References references(long ws, List<Message> rows) {
        var items = references.items(
                ws, rows.stream().map(Message::itemId).distinct().toList());
        var persons = references.developers(
                ws,
                rows.stream()
                        .map(Message::person)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList());
        return new References(items, persons);
    }

    private record References(Map<Long, ItemRefDTO> items, Map<Long, ReviewPersonDTO> persons) {
        ReviewFeedbackDTO summary(Message row, @Nullable String body) {
            return new ReviewFeedbackDTO(
                    row.id(),
                    row.reviewId(),
                    items.get(row.itemId()),
                    row.person() == null ? null : persons.get(row.person()),
                    FeedbackDestination.ON_WORK,
                    FeedbackState.DELIVERED,
                    null,
                    FeedbackLocation.valueOf(row.location()),
                    null,
                    row.deliveredAt(),
                    row.deliveredAt(),
                    body == null ? null : body.substring(0, Math.min(body.length(), PREVIEW_LENGTH)),
                    body != null && body.length() > PREVIEW_LENGTH,
                    body == null && !row.withdrawn(),
                    1,
                    new FeedbackCopyCountsDTO(0, 0, row.withdrawn() ? 0 : 1, 0, 0, row.withdrawn() ? 1 : 0),
                    row.withdrawn());
        }
    }
}
