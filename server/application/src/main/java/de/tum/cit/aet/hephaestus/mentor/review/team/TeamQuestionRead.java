package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestions;
import de.tum.cit.aet.hephaestus.mentor.runtime.BasisEdge;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorTeamAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamAttemptLease;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamReadHold;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceReads;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackPlaces;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * The read transaction of a team question's answer (RV3b4, what the turn reads): it holds the team and the reviews it
 * reads, reads the review's packet, the question and the messages before it, and records as the attempt's basis what
 * reached the call. No model call runs inside it. It reads no goal, no personal message and no personal advice: the
 * transaction binds the team, so row-level security opens no personal row.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TeamQuestionRead {
    private final MentorTeamAttempts attempts;
    private final SealedReviewReads reads;
    private final TeamDecisionReads decisions;
    private final TeamGuidanceReads guidance;
    private final FeedbackModeQuery feedbackModes;
    private final PracticeVersions practices;
    private final TeamQuestions questions;
    private final AccountSummaryQuery accounts;
    private final AccountIdentityQuery identities;
    private final GitProviderRegistry providers;
    private final ObjectMapper mapper;

    public sealed interface Read {}

    /** What the call reads, and the members' names that its reply must not use. */
    public record Packet(
            SealedReviewRef review,
            TeamQuestionPacket packet,
            ContextPacket.Ready ready,
            TeamSealReply.MemberNames memberNames)
            implements Read {
        @Override
        public String toString() {
            return "TeamQuestionRead.Packet[review=" + review.reviewId() + "]";
        }
    }

    /** The lease no longer holds the attempt. */
    public record Lost() implements Read {}

    /** The question may no longer be answered, for {@code reason}. */
    public record Refused(MentorRequest.EndReason reason) implements Read {}

    /** The question and the review's cause do not fit in the packet together. */
    public record TooLarge() implements Read {}

    @Transactional
    public Read read(TeamAttemptLease lease) {
        var team = lease.team();
        long workspace = team.workspaceId();
        UUID teamId = team.teamId();
        var asked = attempts.questionOf(lease).orElse(null);
        var review = attempts.sealedOf(lease).orElse(null);
        if (asked == null || review == null) return new Lost();
        UUID reviewId = review.reviewId();
        // The hold locks every review that the read reads, so the earlier review is found before it, unlocked, and
        // read again under the hold.
        var reviewIds = new ArrayList<UUID>();
        reviewIds.add(reviewId);
        reads.previousForTeam(workspace, teamId, reviewId).ifPresent(previous -> reviewIds.add(previous.reviewId()));
        List<Long> members;
        switch (attempts.holdForRead(lease, reviewIds)) {
            case TeamReadHold.Held held -> members = held.members();
            case TeamReadHold.Lost _ -> {
                return new Lost();
            }
            case TeamReadHold.Refused refused -> {
                return new Refused(refused.reason());
            }
        }
        var question = questions.find(workspace, teamId, asked.messageId()).orElse(null);
        if (question == null || !question.reviewId().equals(reviewId))
            return new Refused(MentorRequest.EndReason.SOURCE_DELETED);
        var sealedAt = reads.sealedAt(workspace, teamId, reviewId).orElse(null);
        if (sealedAt == null) return new Refused(MentorRequest.EndReason.AUTHORIZATION_CHANGED);
        var results = reads.forTeam(workspace, teamId, reviewId);
        // No row means that the review's version ended, or that an erasure froze one of its results: nothing reads.
        if (results.isEmpty()) return new Refused(MentorRequest.EndReason.BASIS_CHANGED);
        var previous = reads.previousForTeam(workspace, teamId, reviewId)
                .filter(earlier -> reviewIds.contains(earlier.reviewId()))
                .orElse(null);
        List<TeamDecisionReads.Head> current =
                decisions.current(workspace, teamId, results.getFirst().teamItemId());
        var read = new TeamSealRead.Postable(results, previous, current, guidance.currentForTeam(workspace, teamId));
        var chosen = askable(read, feedbackModes.effectivePlaces(workspace, read.practiceIds()));
        // Condition (a): of this review's results, only those that every current member already reads.
        var shown = questions.readableByTheTeam(
                workspace,
                teamId,
                reviewId,
                chosen.results().stream().map(row -> row.result().id()).toList());
        var readable = chosen.results().stream()
                .filter(row -> shown.contains(row.result().id()))
                .toList();
        Set<UUID> ended = readable.isEmpty() || chosen.decisions().isEmpty()
                ? Set.of()
                : reads.endedVersions(
                        workspace,
                        readable.getFirst().teamItemId(),
                        chosen.decisions().stream()
                                .map(TeamDecisionReads.Head::versionId)
                                .toList());
        var memberNames = TeamSealRead.names(members, accounts, identities, providers);
        var input = new TeamSealPacket.Input(
                workspace,
                teamId,
                reviewId,
                sealedAt,
                readable,
                chosen.previous(),
                chosen.decisions(),
                ended,
                chosen.guidance(),
                memberNames,
                TeamSealRead.practiceNames(practices, workspace, readable, chosen.previous()));
        var earlier =
                questions.before(workspace, teamId, question.threadId(), question.seq(), TeamQuestionPacket.EARLIER);
        // Every row of the review read its one version.
        UUID version = results.getFirst().versionId();
        if (!(TeamQuestionPacket.fit(mapper, input, version, question, earlier)
                instanceof TeamQuestionPacket.Fitted(var called, var ready))) return new TooLarge();
        if (!attempts.recordBasis(lease, edges(called))) return new Lost();
        return new Packet(review, called, ready, memberNames);
    }

    /**
     * What a question may read. A member asks, so this review's results from an {@code ON_REQUEST} practice may answer
     * it, as those of a practice that Hephaestus shows unasked; an {@code OFF} or stopped practice shows nothing. The
     * earlier review's results, the decisions and the guidance come only from practices that Hephaestus shows unasked.
     * After a resume the practice answers again, also about a review from before the stop: the member asks now, and
     * every member can read the result. A seal post that is made after the stop leaves it out. A practice without
     * places is off.
     */
    static TeamSealRead.Postable askable(TeamSealRead.Postable read, Map<Long, FeedbackPlaces> places) {
        var unasked = TeamSealRead.postable(read, places, Set.of());
        return new TeamSealRead.Postable(
                read.results().stream()
                        .filter(row -> places.getOrDefault(
                                        row.result().candidate().practiceId(), FeedbackPlaces.of(FeedbackMode.OFF))
                                .destinations()
                                .contains(FeedbackDestination.CONVERSATION))
                        .toList(),
                unasked.previous(),
                unasked.decisions(),
                unasked.guidance());
    }

    private static List<BasisEdge> edges(TeamQuestionPacket packet) {
        return packet.sources().stream()
                .map(source -> new BasisEdge(source.kind(), source.id().toString(), source.revision(), source.at()))
                .toList();
    }
}
