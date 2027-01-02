package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackQueryRepository.Message;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackQueryRepository.OnItem;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackDestinationCountDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.ReviewFeedbackDTO;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPersonDTO;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FeedbackListReadQuery {
    private final OwnerScope owners;
    private final FeedbackQueryRepository queries;
    private final FeedbackBasisRead basis;
    private final ProductReferenceQuery references;
    private final LearningEntries learning;
    private final ObjectMapper mapper;

    public long count(long workspaceId, FeedbackQueryFilter filter, QuoteAccess access) {
        owners.keepWorkspaceJob(workspaceId);
        return total(open(workspaceId, parameter(workspaceId, filter), access));
    }

    /** How much feedback is on each piece of work that the reader may open. */
    private List<OnItem> open(long workspaceId, String filter, QuoteAccess access) {
        return queries.byItem(workspaceId, filter).stream()
                .filter(row -> access.mayOpen(row.item()))
                .toList();
    }

    private static long total(List<OnItem> rows) {
        return rows.stream().mapToLong(OnItem::count).sum();
    }

    /** Each message is on the work, so the tool of the work is its destination. */
    public List<FeedbackDestinationCountDTO> destinations(
            long workspaceId, FeedbackQueryFilter filter, QuoteAccess access) {
        owners.keepWorkspaceJob(workspaceId);
        var counts = new TreeMap<@Nullable String, Integer>(Comparator.nullsLast(Comparator.naturalOrder()));
        for (var row : open(workspaceId, parameter(workspaceId, filter), access)) {
            counts.merge(new ItemKind(row.kind()).sourceTool(), row.count(), Integer::sum);
        }
        return counts.entrySet().stream()
                .map(entry -> new FeedbackDestinationCountDTO(entry.getKey(), entry.getValue()))
                .toList();
    }

    /**
     * The filter as the queries read it. Learning finds the practice that it names, and the queries compare only the
     * ID in {@code practiceIds}. An empty list matches no feedback.
     */
    private String parameter(long workspaceId, FeedbackQueryFilter filter) {
        ObjectNode parameter = mapper.valueToTree(filter);
        var practice = filter.practiceSlug();
        if (practice != null) {
            var ids = parameter.putArray("practiceIds");
            learning.withKeys(workspaceId, List.of(practice)).stream()
                    .filter(entry -> entry.type() == LearningType.PRACTICE)
                    .forEach(entry -> ids.add(entry.id()));
        }
        return mapper.writeValueAsString(parameter);
    }

    public Page<ReviewFeedbackDTO> list(
            long workspaceId, FeedbackQueryFilter filter, Pageable pageable, QuoteAccess access) {
        owners.keepWorkspaceJob(workspaceId);
        var request = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());
        var filterJson = parameter(workspaceId, filter);
        var open = open(workspaceId, filterJson, access);
        var items = open.stream().map(OnItem::item).toList();
        var rows = queries.page(workspaceId, filterJson, items, request);
        var refs = references(workspaceId, rows);
        return new PageImpl<>(rows.stream().map(refs::summary).toList(), request, total(open));
    }

    record Detail(ReviewFeedbackDTO summary, FeedbackBasisRead.Snapshot snapshot) {}

    public Message message(long ws, UUID id) {
        owners.keepWorkspaceJob(ws);
        return queries.message(ws, id).orElseThrow(() -> new EntityNotFoundException("Feedback", id.toString()));
    }

    public Detail detail(long ws, UUID id, QuoteAccess access) {
        var rows = List.of(message(ws, id));
        var snapshot = basis.readAll(ws, rows, access).get(id);
        if (snapshot == null) throw new EntityNotFoundException("Feedback", id.toString());
        return new Detail(references(ws, rows).summary(snapshot.message()), snapshot);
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
        ReviewFeedbackDTO summary(Message row) {
            return new ReviewFeedbackDTO(
                    row.id(),
                    row.reviewId(),
                    items.get(row.itemId()),
                    row.person() == null ? null : persons.get(row.person()),
                    row.deliveredAt(),
                    row.withdrawn());
        }
    }
}
