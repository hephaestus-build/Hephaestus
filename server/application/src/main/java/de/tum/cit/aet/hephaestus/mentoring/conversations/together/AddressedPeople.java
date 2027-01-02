package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.context.queries.ObservedItems;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewedAuthors;
import java.util.HashSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Whom the shared session of an item writes to. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class AddressedPeople {
    private final OwnerScope owners;
    private final ReviewedAuthors authors;
    private final FeedbackDeliveryRepository entries;
    private final ItemNewsRepository news;
    private final ObservedItems items;

    /**
     * The author, whom the feedback plan names on the work, and who wrote to Hephaestus there. Only people whose account
     * of the tool is linked. The caller asks whether each of them is a member now and which AI they chose.
     */
    @Transactional(readOnly = true)
    public Set<Long> on(long workspace, long item) {
        owners.keepWorkspaceJob(workspace);
        var people = new HashSet<>(authors.of(workspace, item));
        people.addAll(entries.addressed(workspace, item, Place.WORK, Set.of(Entry.State.PLANNED, Entry.State.SAYING)));
        people.addAll(news.writers(workspace, item));
        return items.linked(workspace, item, people);
    }
}
