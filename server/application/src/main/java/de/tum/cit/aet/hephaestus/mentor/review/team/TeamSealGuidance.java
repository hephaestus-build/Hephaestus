package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.mentor.practices.spi.TeamGuidanceWrites;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape.Path;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape.Rule;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamGuidanceChange;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamGuidanceChange.Invalid;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SealedReviewReads.SealedTeamResult;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * The check of the guidance changes in a seal post's reply (TEAM-GUIDANCE § 3.2). Only a practice that the review
 * assessed gets a change, at most one: guidance rests on the review that writes it. Each entry stands alone: an entry
 * that fails any check is left out as {@link Invalid} with its reason, and the post goes on without
 * it. Only a {@code guidance} field that is no array refuses the reply as a whole, as any other malformed field does.
 *
 * <p>The shape checks come first, so an entry that the tool's schema refuses is {@link Invalid.Reason#SHAPE} or
 * {@link Invalid.Reason#UNKNOWN_VALUE}, whatever its practice. Its {@link ReplyShape} names the field and the rule.
 */
final class TeamSealGuidance {

    /** At most this many code points of one guidance text. */
    static final int MAX_TEXT = 2_000;

    /** The fields of a revise entry, each required. */
    static final Set<String> REVISE = Set.of("practice", "change", "text", "observations", "decisions");

    /** The fields of a retire entry, each required. */
    static final Set<String> RETIRE = Set.of("practice", "change", "reason");

    private TeamSealGuidance() {}

    /**
     * The read changes, one for each entry in the reply's order, or null when the field is no array. An absent or null
     * field is no change.
     */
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
            changes.add(check(entry, assessed, practices, packet, memberNames));
        }
        return changes;
    }

    /** @param practices the practices that an earlier entry of the reply already changes; this one is added */
    private static TeamGuidanceChange check(
            JsonNode entry,
            Map<Long, SealedTeamResult> assessed,
            Set<Long> practices,
            TeamSealPacket packet,
            TeamSealReply.MemberNames memberNames) {
        if (!entry.isObject()) return shape(null, Path.GUIDANCE_ENTRY, Rule.WRONG_TYPE);
        var practice = entry.get("practice");
        if (practice == null) return shape(null, Path.GUIDANCE_ENTRY, Rule.MISSING_KEY);
        if (!practice.canConvertToExactIntegral()) return shape(null, Path.GUIDANCE_PRACTICE, Rule.WRONG_TYPE);
        // The schema's integer has no range, so a practice past a long is the one shape that only the check refuses.
        if (!practice.canConvertToLong()) return shape(null, Path.GUIDANCE_PRACTICE, Rule.OUT_OF_RANGE);
        long practiceId = practice.asLong();
        var names = Set.copyOf(entry.propertyNames());
        boolean revise;
        switch (entry.path("change").asString("")) {
            case "REVISE" -> {
                if (!REVISE.equals(names)) {
                    return shape(practiceId, Path.GUIDANCE_ENTRY, TeamSealReply.keysRule(names, REVISE));
                }
                var typed = typed(entry);
                if (typed != null) return new Invalid(practiceId, Invalid.Reason.SHAPE, typed);
                revise = true;
            }
            case "RETIRE" -> {
                if (!RETIRE.equals(names)) {
                    return shape(practiceId, Path.GUIDANCE_ENTRY, TeamSealReply.keysRule(names, RETIRE));
                }
                if (reason(entry) == null) return unknownValue(practiceId, Path.GUIDANCE_REASON);
                revise = false;
            }
            default -> {
                // Without the change, the entry is of no kind, so the missing key is all that its shape can name.
                if (!entry.has("change")) {
                    return new Invalid(
                            practiceId,
                            Invalid.Reason.UNKNOWN_VALUE,
                            new ReplyShape(Path.GUIDANCE_ENTRY, Rule.MISSING_KEY));
                }
                return unknownValue(practiceId, Path.GUIDANCE_CHANGE);
            }
        }
        var row = assessed.get(practiceId);
        if (row == null) return new Invalid(practiceId, Invalid.Reason.NOT_ASSESSED);
        if (!practices.add(practiceId)) return new Invalid(practiceId, Invalid.Reason.DUPLICATE);
        return revise ? revise(entry, practiceId, packet, memberNames) : retire(entry, practiceId, row, packet);
    }

    private static Invalid shape(@Nullable Long practiceId, Path path, Rule rule) {
        return new Invalid(practiceId, Invalid.Reason.SHAPE, new ReplyShape(path, rule));
    }

    private static Invalid unknownValue(long practiceId, Path path) {
        return new Invalid(practiceId, Invalid.Reason.UNKNOWN_VALUE, new ReplyShape(path, Rule.UNKNOWN_VALUE));
    }

    /** Where a revise entry's text is no string, or its observations or decisions are no ids; null when none is. */
    private static @Nullable ReplyShape typed(JsonNode entry) {
        if (!entry.get("text").isString()) return new ReplyShape(Path.GUIDANCE_TEXT, Rule.WRONG_TYPE);
        var observations = entry.get("observations");
        if (TeamSealReply.ids(observations) == null) {
            return new ReplyShape(Path.GUIDANCE_OBSERVATIONS, TeamSealReply.idsRule(observations));
        }
        var decisions = entry.get("decisions");
        if (TeamSealReply.ids(decisions) == null) {
            return new ReplyShape(Path.GUIDANCE_DECISIONS, TeamSealReply.idsRule(decisions));
        }
        return null;
    }

    /** The retire's reason, or null when it is not one that the check knows. */
    private static TeamGuidanceWrites.@Nullable RetireReason reason(JsonNode entry) {
        return switch (entry.path("reason").asString("")) {
            case "RESOLVED" -> TeamGuidanceWrites.RetireReason.RESOLVED;
            case "NO_LONGER_APPLIES" -> TeamGuidanceWrites.RetireReason.NO_LONGER_APPLIES;
            default -> null;
        };
    }

    /** A revise entry of the right shape for a practice that the review assessed. */
    private static TeamGuidanceChange revise(
            JsonNode entry, long practiceId, TeamSealPacket packet, TeamSealReply.MemberNames memberNames) {
        String text = entry.get("text").asString();
        var observations = Objects.requireNonNull(TeamSealReply.ids(entry.get("observations")));
        var decisions = Objects.requireNonNull(TeamSealReply.ids(entry.get("decisions")));
        if (!TeamSealReply.storable(text, MAX_TEXT) || TeamSealReply.wording(text, memberNames) != null) {
            return new Invalid(practiceId, Invalid.Reason.TEXT);
        }
        var sources = observations.isEmpty() ? null : sources(packet, practiceId, observations, decisions);
        if (sources == null) return new Invalid(practiceId, Invalid.Reason.SOURCES);
        return new TeamGuidanceChange.Revise(practiceId, packet.guidance().get(practiceId), text, sources);
    }

    /**
     * A retire entry of the right shape for a practice that the review assessed. A retire is earned by the review:
     * {@code RESOLVED} only when it met the practice, {@code NO_LONGER_APPLIES} only when the practice does not apply
     * to the work. It retires only guidance that the call read.
     */
    private static TeamGuidanceChange retire(
            JsonNode entry, long practiceId, SealedTeamResult row, TeamSealPacket packet) {
        var reason = Objects.requireNonNull(reason(entry));
        var outcome = row.result().candidate().outcome();
        boolean earned = reason == TeamGuidanceWrites.RetireReason.RESOLVED
                ? outcome == ResultOutcome.MET
                : outcome == ResultOutcome.DOES_NOT_APPLY;
        if (!earned) return new Invalid(practiceId, Invalid.Reason.UNEARNED);
        @Nullable UUID seen = packet.guidance().get(practiceId);
        if (seen == null) return new Invalid(practiceId, Invalid.Reason.NOTHING_TO_RETIRE);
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
