package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestions;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamQuestionBasis;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamQuestionRef;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceReads;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The check that the rows an answer to a member's team question rests on still read (RV3b4). It runs before the call
 * leaves and at the commit, in the caller's transaction, and takes no lock of its own: the mode reads take none, as
 * the seal post's.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamQuestionBasisCheck implements TeamQuestionBasis {
    private final TeamQuestions discussion;
    private final SealedReviewReads reads;
    private final TeamDecisionReads decisions;
    private final TeamGuidanceReads guidance;
    private final FeedbackModeQuery feedbackModes;

    /**
     * The question must still have its words, and each earlier message that was read must still show its words: a
     * redaction removes it from the newest messages before the question. Each result must still be read: this review's
     * from a practice that is not {@code OFF} and that every current member reads, an earlier review's from a practice
     * that shows its feedback unasked. Each decision and guidance revision must still be current, and from such a
     * practice.
     */
    @Override
    public boolean current(
            ReviewScope.Team team, TeamQuestionRef asked, Map<TeamMessageSourceKind, Set<UUID>> sources) {
        long workspace = team.workspaceId();
        UUID teamId = team.teamId();
        UUID reviewId = asked.reviewId();
        var question = discussion.find(workspace, teamId, asked.messageId()).orElse(null);
        var messages = new HashSet<>(sources.getOrDefault(TeamMessageSourceKind.MESSAGE, Set.of()));
        if (question == null || !question.reviewId().equals(reviewId) || !messages.remove(question.messageId()))
            return false;
        if (!messages.isEmpty()) {
            var shown =
                    discussion.before(workspace, teamId, question.threadId(), question.seq(), messages.size()).stream()
                            .map(TeamQuestions.Earlier::messageId)
                            .collect(Collectors.toSet());
            if (!shown.containsAll(messages)) return false;
        }
        var cited = sources.getOrDefault(TeamMessageSourceKind.RESULT, Set.of());
        var rows = reads.forTeam(workspace, teamId, reviewId);
        Set<Long> requested = new HashSet<>();
        Set<Long> unasked = new HashSet<>();
        var current = new HashSet<UUID>();
        for (var row : rows) {
            if (!cited.contains(row.result().id())) continue;
            current.add(row.result().id());
            requested.add(row.result().candidate().practiceId());
        }
        var earlier = new HashSet<>(sources.getOrDefault(TeamMessageSourceKind.REVIEW, Set.of()));
        earlier.remove(reviewId);
        var found = new HashSet<>(current);
        if (!earlier.isEmpty()) {
            var previous = reads.previousForTeam(workspace, teamId, reviewId).orElse(null);
            if (previous == null || !earlier.equals(Set.of(previous.reviewId()))) return false;
            for (var row : previous.results()) {
                if (!cited.contains(row.result().id())
                        || current.contains(row.result().id())) continue;
                found.add(row.result().id());
                unasked.add(row.result().candidate().practiceId());
            }
        }
        if (!found.containsAll(cited)) return false;
        // Condition (a): this review's results only while every current member reads each of them.
        if (!current.isEmpty()
                && !discussion
                        .readableByTheTeam(workspace, teamId, reviewId, current)
                        .containsAll(current)) return false;
        var decided = sources.getOrDefault(TeamMessageSourceKind.DECISION, Set.of());
        if (!decided.isEmpty()) {
            if (rows.isEmpty()) return false;
            var heads = decisions.current(workspace, teamId, rows.getFirst().teamItemId()).stream()
                    .filter(head -> decided.contains(head.id()))
                    .toList();
            if (heads.size() != decided.size()) return false;
            heads.forEach(head -> unasked.add(head.practiceId()));
        }
        var advised = sources.getOrDefault(TeamMessageSourceKind.ADVICE, Set.of());
        if (!advised.isEmpty()) {
            var revisions = guidance.currentForTeam(workspace, teamId).stream()
                    .filter(revision -> advised.contains(revision.revisionId()))
                    .toList();
            if (revisions.size() != advised.size()) return false;
            revisions.forEach(revision -> unasked.add(revision.practiceId()));
        }
        var practices = new HashSet<>(requested);
        practices.addAll(unasked);
        if (practices.isEmpty()) return true;
        Map<Long, FeedbackPlaces> places = feedbackModes.effectivePlaces(workspace, List.copyOf(practices));
        var none = FeedbackPlaces.of(FeedbackMode.OFF);
        return requested.stream().allMatch(practice -> onRequest(places.getOrDefault(practice, none)))
                && unasked.stream().allMatch(practice -> unasked(places.getOrDefault(practice, none)));
    }

    /**
     * A practice whose feedback a member may ask for in the team's discussion: any mode but {@code OFF}, unless it is
     * stopped.
     */
    private static boolean onRequest(FeedbackPlaces places) {
        return places.destinations().contains(FeedbackDestination.CONVERSATION);
    }

    private static boolean unasked(FeedbackPlaces places) {
        return places.allowsUnasked(FeedbackDestination.CONVERSATION);
    }
}
