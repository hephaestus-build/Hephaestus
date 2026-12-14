package de.tum.cit.aet.hephaestus.agent.context.providers;

import de.tum.cit.aet.hephaestus.agent.context.HistoryCopies;
import de.tum.cit.aet.hephaestus.agent.context.HistoryCopy;
import de.tum.cit.aet.hephaestus.agent.context.PublicFeedbackSnapshot;
import de.tum.cit.aet.hephaestus.agent.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.integration.core.framework.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackHistoryEntry;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.practices.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.practices.spi.ResultHistoryEntry;
import de.tum.cit.aet.hephaestus.practices.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAssignmentSnapshot;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewHistoryContentSource {
    private final ResultHistoryQuery results;
    private final FeedbackHistoryQuery feedback;
    private final HistoryCopies copies;
    private final HistoryCustodyQuery custody;
    private final RegisteredItemLabels labels;
    private final ObjectMapper mapper;

    /**
     * A result's own copy record is complete, so it names the people of every result that it copied. A source job is
     * kept beside it while its receipt vouches: the receipt also names the people whom that job read after the result,
     * and the next result then keeps their names after the receipt expires. Other source jobs are left out, because an
     * erasure can remove the receipt of a job whose result it keeps.
     */
    public List<ResultHistoryEntry> previousResults(ReviewAssignmentSnapshot assignment) {
        long workspaceId = assignment.item().workspaceId();
        var previous = results.forAssignment(workspaceId, assignment.id(), 20);
        var receipts = custody.findEach(
                workspaceId,
                previous.stream()
                        .flatMap(entry -> entry.sourceJobIds().stream())
                        .distinct()
                        .toList());
        return previous.stream()
                .filter(entry -> copies.record(new HistoryCopy(
                        entry.copyAuthorityComplete(),
                        entry.copiedIdentities(),
                        entry.repositoryIds(),
                        entry.sourceJobIds().stream()
                                .filter(job -> {
                                    var receipt = receipts.get(job);
                                    return receipt != null && receipt.complete();
                                })
                                .toList())))
                .toList();
    }

    public PublicHistoryRead publicSameItemFeedback(ReviewJob job, List<ReviewAssignmentSnapshot> assignments) {
        var selected = new ArrayList<FeedbackHistoryEntry>();
        var delivered = new ArrayList<FeedbackHistoryEntry>();
        var itemIds = assignments.stream()
                .map(entry -> entry.item().itemId())
                .distinct()
                .toList();
        var viewers = assignments.stream()
                .map(ReviewAssignmentSnapshot::developerId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (itemIds.size() != 1) throw new IllegalArgumentException("Public history requires one item");
        // Issued before the page is read, and covering entries that the bounded page cannot show. Feedback that
        // another review delivers between the two reads is then on the page but not in the context, so the
        // preparation and write fences refuse the context as changed history; read the other way round, the context
        // could vouch for an entry that the composer never saw.
        String publicationContext = viewers.isEmpty()
                ? null
                : feedback.publicationContext(job.getWorkspaceId(), itemIds.getFirst(), job.getReviewId(), viewers);
        for (long viewer : viewers)
            for (var entry : feedback.deliveredOnWork(
                    job.getWorkspaceId(), itemIds.getFirst(), viewer, job.getReviewId(), 100)) {
                delivered.add(entry);
                if (entry.body() == null) continue;
                if (!copies.of(entry).complete())
                    throw new ResultAdmissionService.PublicHistoryRefusedException(
                            "Historical feedback has no complete copy authority");
                selected.add(entry);
            }
        var item = assignments.getFirst().item();
        var label = labels.labels(job.getWorkspaceId(), List.of(item)).get(item.itemId());
        var ref = new ItemRefDTO(
                Long.toString(item.itemId()),
                item.kind().value(),
                item.parentId() == null ? null : Long.toString(item.parentId()),
                label == null ? null : label.integration(),
                label == null
                        ? item.kind().value()
                        : label.noun() + (label.number() == null ? "" : " #" + label.number()),
                label == null ? null : label.title(),
                label == null ? null : label.url(),
                label == null ? null : label.container(),
                item.path(),
                null);
        var projection = selected.stream()
                .map(entry -> mapper.treeToValue(entry.publicHistory(), PublicFeedbackSnapshot.Entry.class))
                .toList();
        return new PublicHistoryRead(
                new PublicFeedbackSnapshot(
                        Instant.now(), publicationContext, new PublicFeedbackSnapshot.History(ref, projection)),
                selected.stream().map(copies::of).toList(),
                HistoryCopies.people(delivered));
    }

    /**
     * @param people everyone whose words the pieces delivered on this work can hold, also those that are not listed
     *     because their words may not be read now; null when not all of them are known
     */
    public record PublicHistoryRead(
            PublicFeedbackSnapshot response,
            List<HistoryCopy> copies,
            @Nullable List<PersonCopyIdentity> people) {
        public PublicHistoryRead {
            copies = List.copyOf(copies);
            people = people == null ? null : List.copyOf(people);
        }
    }
}
