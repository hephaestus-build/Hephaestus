package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads the copy record of feedback that an earlier release wrote: the people whose words its own composition read. A
 * person's erasure reads the same rows to find the feedback that can hold their words. A record is complete when it
 * names all of them. A record that is not complete names everyone whose words the feedback may contain. Nothing writes
 * such a record any more.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackCopiedIdentities {
    private final FeedbackCopiedIdentityRepository copies;

    /** The recorded people of each of these pieces that names any. */
    @Transactional(readOnly = true)
    public Map<UUID, List<PersonCopyIdentity>> recorded(long workspaceId, Collection<UUID> feedbackIds) {
        if (feedbackIds.isEmpty()) return Map.of();
        return copies.findByWorkspaceIdAndFeedbackIdInOrderById(workspaceId, feedbackIds).stream()
                .collect(Collectors.groupingBy(
                        FeedbackCopiedIdentity::getFeedbackId,
                        Collectors.mapping(FeedbackCopiedIdentity::identity, Collectors.toList())));
    }
}
