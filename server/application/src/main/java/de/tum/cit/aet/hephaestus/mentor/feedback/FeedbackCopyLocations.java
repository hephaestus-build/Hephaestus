package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationReplies;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where the copies of feedback are outside Hephaestus. A delete of feedback takes its copy rows, but a comment on the
 * work or a Slack reply stays with its provider. So each delete first keeps these places for the people whose erasure
 * must ask for their removal (#5584). A place ends when the erasure of its person resolved it, or after one more feedback
 * retention period. {@code person_row_sweep} deletes the places of a purged workspace, and gives those of an unclaimed
 * account to the account that claims it.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackCopyLocations {
    private final FeedbackCopyLocationRepository rows;
    private final PersonConversationReplies replies;
    private final FeedbackCopyCleanupCustody custody;
    private final Clock clock;

    /**
     * @param provider the provider's link or reference of the copy, or the work of a copy that no readback could settle
     * @param settledAnswer whether a receipt settled this conversation copy, so nothing writes it any more
     * @param slackReply the Slack reply that may hold the words of a settled conversation copy
     */
    public record Place(
            @Nullable String provider,
            boolean settledAnswer,
            @Nullable String slackReply) {
        public @Nullable String locator() {
            return provider != null ? provider : slackReply;
        }
    }

    /** The place of each of these copies. A conversation copy whose words stayed in Hephaestus has no locator. */
    @Transactional(readOnly = true)
    public Map<UUID, Place> of(long workspaceId, Collection<UUID> copyIds) {
        return places(workspaceId, copyIds);
    }

    private Map<UUID, Place> places(long workspaceId, Collection<UUID> copyIds) {
        if (copyIds.isEmpty()) return Map.of();
        var found = rows.places(workspaceId, copyIds.toArray(UUID[]::new));
        var claims = new LinkedHashMap<UUID, PersonConversationReplies.Claim>();
        for (var place : found) {
            UUID turn = place.getTurn();
            Instant claimedAt = place.getClaimedAt();
            if (place.getSettledAnswer() && turn != null && claimedAt != null)
                claims.put(place.getId(), new PersonConversationReplies.Claim(turn, claimedAt));
        }
        var located = claims.isEmpty()
                ? Map.<PersonConversationReplies.Claim, String>of()
                : replies.slackReplies(workspaceId, claims.values());
        var unchecked = unchecked(workspaceId, found);
        var places = new LinkedHashMap<UUID, Place>();
        for (var place : found) {
            var claim = claims.get(place.getId());
            String locator = place.getLocator() != null ? place.getLocator() : unchecked.get(place.getId());
            places.put(place.getId(), new Place(locator, claim != null, claim == null ? null : located.get(claim)));
        }
        return places;
    }

    /** The copies that no readback could settle, so they may be on their work. */
    private Map<UUID, String> unchecked(long workspaceId, List<FeedbackCopyLocationRepository.Place> found) {
        var uncertain = found.stream()
                .filter(place -> place.getUncertain() && place.getLocator() == null)
                .toList();
        if (uncertain.isEmpty()) return Map.of();
        var work = custody.unansweredWork(
                workspaceId,
                uncertain.stream()
                        .map(FeedbackCopyLocationRepository.Place::getFeedbackId)
                        .collect(Collectors.toSet()));
        var locators = new LinkedHashMap<UUID, String>();
        for (var place : uncertain) {
            String address = work.get(place.getFeedbackId());
            if (address != null)
                locators.put(place.getId(), FeedbackCopyCleanupCustody.unansweredLocator(place.getId(), address));
        }
        return locators;
    }

    /**
     * Keeps the places of these copies, in the transaction that deletes them and before it deletes them. Returns the
     * copies whose places it kept. A copy that another delete took since is not one of them, because that delete kept
     * its place.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<UUID> keep(long workspaceId, Collection<UUID> copyIds) {
        return keepLocations(workspaceId, copyIds);
    }

    private List<UUID> keepLocations(long workspaceId, Collection<UUID> copyIds) {
        var outside = new LinkedHashMap<UUID, String>();
        places(workspaceId, copyIds).forEach((copy, place) -> {
            String locator = place.locator();
            if (locator != null) outside.put(copy, locator);
        });
        if (outside.isEmpty()) return List.of();
        return rows.keep(
                workspaceId,
                outside.keySet().toArray(UUID[]::new),
                outside.values().toArray(String[]::new),
                clock.instant());
    }

    /** {@link #keep} for every copy of these feedback. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void keepOf(long workspaceId, Collection<UUID> feedbackIds) {
        keepLocations(workspaceId, rows.copyIds(workspaceId, feedbackIds.toArray(UUID[]::new)));
    }

    public List<Long> workspacesWithExpired(Instant cutoff) {
        return rows.workspacesWithExpired(cutoff);
    }

    /** Ends the places recorded by the cutoff before this run keeps any new ones. */
    public void deleteExpired(long workspaceId, Instant cutoff) {
        rows.deleteUntil(workspaceId, cutoff);
    }
}
