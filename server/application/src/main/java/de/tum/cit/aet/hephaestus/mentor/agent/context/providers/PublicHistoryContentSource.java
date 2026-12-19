package de.tum.cit.aet.hephaestus.mentor.agent.context.providers;

import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopies;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopy;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.framework.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.mentor.agent.context.PublicFeedbackSnapshot;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackHistoryEntry;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemRefDTO;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** The feedback already delivered on one work, as the composition of a public package reads it. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PublicHistoryContentSource {
    private final FeedbackHistoryQuery feedback;
    private final HistoryCopies copies;
    private final RegisteredItemLabels labels;
    private final ObjectMapper mapper;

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
                if (!copies.of(entry.custody()).complete())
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
                selected.stream().map(entry -> copies.of(entry.custody())).toList(),
                FeedbackHistoryEntry.people(delivered));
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
