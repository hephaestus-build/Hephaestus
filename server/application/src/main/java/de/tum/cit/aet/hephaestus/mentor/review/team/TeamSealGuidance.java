package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.mentor.runtime.TeamGuidanceChange;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.SealedReviewReads.SealedTeamResult;
import de.tum.cit.aet.hephaestus.practices.spi.TeamGuidanceWrites;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * The check of the guidance changes in a seal post's reply (TEAM-GUIDANCE § 3.2). Only a practice that the review
 * assessed gets a change, at most one: guidance rests on the review that writes it. A reply whose guidance has the
 * wrong shape is refused as a whole, as any other malformed field is. A change whose text or sources fail their own
 * check is left out as {@link TeamGuidanceChange.Invalid}, and the post goes on without it.
 */
final class TeamSealGuidance {

    /** At most this many code points of one guidance text. */
    static final int MAX_TEXT = 2_000;

    private static final Set<String> REVISE = Set.of("practice", "change", "text", "observations", "decisions");

    private static final Set<String> RETIRE = Set.of("practice", "change", "reason");

    private TeamSealGuidance() {}

    /** The read changes, or null when the guidance has the wrong shape. An absent or null field is no change. */
    static @Nullable List<TeamGuidanceChange> of(
            @Nullable JsonNode entries, TeamSealPacket packet, TeamSealReply.MemberNames memberNames) {
        if (entries == null || entries.isNull()) return List.of();
        if (!entries.isArray()) return null;
        Map<Long, SealedTeamResult> assessed = new HashMap<>();
        for (var read : packet.results()) {
            if (!read.earlier()) assessed.put(read.row().result().candidate().practiceId(), read.row());
        }
        var changes = new ArrayList<TeamGuidanceChange>();
        var practices = new HashSet<Long>();
        for (var entry : entries) {
            if (!entry.isObject() || !entry.path("practice").canConvertToExactIntegral()) return null;
            long practiceId = entry.get("practice").asLong();
            var row = assessed.get(practiceId);
            if (row == null || !practices.add(practiceId)) return null;
            var names = Set.copyOf(entry.propertyNames());
            @Nullable
            TeamGuidanceChange change = switch (entry.path("change").asString("")) {
                case "REVISE" -> REVISE.equals(names) ? revise(entry, practiceId, packet, memberNames) : null;
                case "RETIRE" -> RETIRE.equals(names) ? retire(entry, practiceId, row, packet) : null;
                default -> null;
            };
            if (change == null) return null;
            changes.add(change);
        }
        return changes;
    }

    /** Null when the entry has the wrong shape. */
    private static @Nullable TeamGuidanceChange revise(
            JsonNode entry, long practiceId, TeamSealPacket packet, TeamSealReply.MemberNames memberNames) {
        var text = entry.get("text");
        var observations = TeamSealReply.ids(entry.get("observations"));
        var decisions = TeamSealReply.ids(entry.get("decisions"));
        if (!text.isString() || observations == null || decisions == null) return null;
        var invalid = new TeamGuidanceChange.Invalid(practiceId);
        if (!TeamSealReply.storable(text.asString(), MAX_TEXT)
                || TeamSealReply.wording(text.asString(), memberNames) != null
                || observations.isEmpty()) return invalid;
        var sources = sources(packet, practiceId, observations, decisions);
        if (sources == null) return invalid;
        return new TeamGuidanceChange.Revise(practiceId, packet.guidance().get(practiceId), text.asString(), sources);
    }

    /**
     * A retire is earned by the review: {@code RESOLVED} only when it met the practice, {@code NO_LONGER_APPLIES} only
     * when the practice does not apply to the work. It retires only guidance that the call read. Null when the entry
     * has the wrong shape.
     */
    private static @Nullable TeamGuidanceChange retire(
            JsonNode entry, long practiceId, SealedTeamResult row, TeamSealPacket packet) {
        var reason = switch (entry.path("reason").asString("")) {
            case "RESOLVED" -> TeamGuidanceWrites.RetireReason.RESOLVED;
            case "NO_LONGER_APPLIES" -> TeamGuidanceWrites.RetireReason.NO_LONGER_APPLIES;
            default -> null;
        };
        if (reason == null) return null;
        var outcome = row.result().candidate().outcome();
        boolean earned = reason == TeamGuidanceWrites.RetireReason.RESOLVED
                ? outcome == ResultOutcome.MET
                : outcome == ResultOutcome.DOES_NOT_APPLY;
        @Nullable UUID seen = packet.guidance().get(practiceId);
        if (!earned || seen == null) return new TeamGuidanceChange.Invalid(practiceId);
        return new TeamGuidanceChange.Retire(practiceId, seen, reason);
    }

    /**
     * The writer's sources for a revision, or null when a cited row is not the practice's in this packet or none is
     * this review's own. The earlier review's results of the practice join the cited ones, so its version is a source
     * and ending it stales the revision (TEAM-PROOF 0a).
     */
    private static TeamGuidanceWrites.@Nullable Sources sources(
            TeamSealPacket packet, long practiceId, Set<UUID> observations, Set<UUID> decisions) {
        var results = new ArrayList<TeamGuidanceWrites.ResultSource>();
        var matched = new HashSet<UUID>();
        boolean ofThisReview = false;
        for (var read : packet.results()) {
            var result = read.row().result();
            if (result.candidate().practiceId() != practiceId) continue;
            boolean cited = observations.contains(result.id());
            if (cited) matched.add(result.id());
            ofThisReview |= cited && !read.earlier();
            if (cited || read.earlier()) {
                results.add(new TeamGuidanceWrites.ResultSource(
                        result.id(), null, read.row().versionId()));
            }
        }
        // The guidance rests on this review: an earlier review's observation alone is not one of it.
        if (!ofThisReview || !matched.equals(observations)) return null;
        var known = packet.usable().stream()
                .filter(decision -> decision.practiceId() == practiceId)
                .map(TeamDecisionReads.Head::id)
                .collect(Collectors.toSet());
        if (!known.containsAll(decisions)) return null;
        return new TeamGuidanceWrites.Sources(results, List.copyOf(decisions));
    }
}
