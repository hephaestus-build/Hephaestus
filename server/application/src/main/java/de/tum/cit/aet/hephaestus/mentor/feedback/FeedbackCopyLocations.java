package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where the copies of feedback are outside Hephaestus. A delete of feedback takes its copy rows, but a comment on the
 * work or a Slack reply stays with its provider. So each delete first keeps these places for the people whose erasure
 * must ask for their removal (#5584). These places expire after one more feedback retention period. An account's own
 * Slack answers keep their locations until erasure. The workspace purge and account claim apply to both kinds.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class FeedbackCopyLocations {
    private final FeedbackCopyLocationRepository rows;
    private final OwnerScope owners;
    private final FeedbackCopyCleanupCustody custody;
    private final Clock clock;

    /**
     * Where an answer is in Slack.
     *
     * @param after the timestamp of the message that it answers
     * @param ts its own timestamp, or null when Slack did not confirm the post
     */
    public record SlackAnswer(
            String team,
            String channel,
            String after,
            @Nullable String ts) {
        String locator(UUID question) {
            return ts == null
                    ? SlackReplyDeletion.possible(team, channel, after)
                    : SlackReplyDeletion.locator(team, channel, ts, question.toString());
        }
    }

    /** The subject of the locked action owns its answer, also after a verified account claim. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void keepSlackAnswer(long workspaceId, long accountId, UUID question, SlackAnswer answer) {
        owners.ofWorkspaceJob(workspaceId);
        rows.keepSlackAnswer(workspaceId, accountId, question, answer.locator(question));
    }

    /** A settled answer can have both a receipt and an earlier post that Slack did not confirm. */
    public record Place(boolean settledAnswer, List<String> locators) {}

    /** The place of each of these copies. A conversation copy whose words stayed in Hephaestus has no locator. */
    @Transactional(readOnly = true)
    public Map<UUID, Place> of(long workspaceId, Collection<UUID> copyIds) {
        return places(workspaceId, copyIds);
    }

    private Map<UUID, Place> places(long workspaceId, Collection<UUID> copyIds) {
        if (copyIds.isEmpty()) return Map.of();
        var found = rows.places(workspaceId, copyIds.toArray(UUID[]::new));
        var unchecked = unchecked(workspaceId, found);
        var places = new LinkedHashMap<UUID, Place>();
        for (var place : found) {
            String locator = place.getLocator() != null ? place.getLocator() : unchecked.get(place.getId());
            var locators = Stream.of(locator, place.getSlackReply(), place.getEarlier())
                    .filter(Objects::nonNull)
                    .toList();
            places.put(place.getId(), new Place(place.getSettledAnswer(), locators));
        }
        return places;
    }

    /** The copies that no readback could settle, so they may be on their work. */
    private Map<UUID, String> unchecked(long workspaceId, List<FeedbackCopyLocationRepository.Place> found) {
        var uncertain = found.stream()
                .filter(place -> place.getUncertain() && !place.getSettledAnswer() && place.getLocator() == null)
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
        var ids = new ArrayList<UUID>();
        var locators = new ArrayList<String>();
        places(workspaceId, copyIds).forEach((copy, place) -> {
            for (var locator : place.locators()) {
                ids.add(copy);
                locators.add(locator);
            }
        });
        if (ids.isEmpty()) return List.of();
        return rows.keep(workspaceId, ids.toArray(UUID[]::new), locators.toArray(String[]::new), clock.instant());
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
