package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamChoicePoints;
import de.tum.cit.aet.hephaestus.mentor.runtime.BasisEdge;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorTeamAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewOutcome;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamAttemptLease;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamReadHold;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceReads;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceReads.TeamGuidanceSince;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.PreviousTeamReview;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.SealedTeamResult;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackPlaces;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * The read transaction of a team seal post (RV3 § 4, read; § 5.2): it holds the team and the reviews it reads, reads
 * them, assembles the packet and records as the attempt's basis what reached the call. No model call runs inside it.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamSealRead {
    private final MentorTeamAttempts attempts;
    private final SealedReviewReads reads;
    private final TeamDecisionReads decisions;
    private final TeamGuidanceReads guidance;
    private final FeedbackModeQuery feedbackModes;
    private final StoppedPractices stoppedPractices;
    private final PracticeVersions practices;
    private final TeamChoicePoints choices;
    private final AccountSummaryQuery accounts;
    private final AccountIdentityQuery identities;
    private final GitProviderRegistry providers;
    private final ObjectMapper mapper;

    sealed interface Read {}

    /**
     * What the call reads, and the members' names that its reply must not use.
     *
     * @param review the sealed review that the call names
     * @param candidates the problems that leave the team a choice, of which the post may prompt one
     */
    record Packet(
            SealedReviewRef review,
            TeamSealPacket packet,
            ContextPacket.Ready ready,
            List<TeamChoices.Candidate> candidates,
            TeamSealReply.MemberNames memberNames)
            implements Read {
        Packet {
            candidates = List.copyOf(candidates);
        }

        @Override
        public String toString() {
            return "TeamSealRead.Packet[review=" + review.reviewId() + "]";
        }
    }

    /** The review ends without a post, for {@code post}. */
    record Silent(ReviewOutcome post) implements Read {}

    /** The lease no longer holds the attempt. */
    record Lost() implements Read {}

    /** The team's authority over the review no longer holds. */
    record Refused(MentorRequest.EndReason reason) implements Read {}

    @Transactional
    public Read read(TeamAttemptLease lease) {
        var team = lease.team();
        long workspace = team.workspaceId();
        var review = attempts.sealedOf(lease).orElse(null);
        if (review == null) return new Lost();
        var reviewId = review.reviewId();
        // The hold locks every review that the read reads, so the earlier review is found before it, unlocked, and
        // read again under the hold.
        var reviewIds = new ArrayList<UUID>();
        reviewIds.add(reviewId);
        reads.previousForTeam(workspace, team.teamId(), reviewId)
                .ifPresent(previous -> reviewIds.add(previous.reviewId()));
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
        var sealedAt = reads.sealedAt(workspace, team.teamId(), reviewId).orElse(null);
        var results = reads.forTeam(workspace, team.teamId(), reviewId);
        if (sealedAt == null || results.isEmpty()) return new Silent(ReviewOutcome.NOTHING_TO_SAY);
        // Under the hold the earlier review can only have gone, never changed: an older one is never read in its place.
        var previous = reads.previousForTeam(workspace, team.teamId(), reviewId)
                .filter(earlier -> reviewIds.contains(earlier.reviewId()))
                .orElse(null);
        long teamItem = results.getFirst().teamItemId();
        var read = new Postable(
                results,
                previous,
                decisions.current(workspace, team.teamId(), teamItem),
                guidance.currentForTeam(workspace, team.teamId()));
        var postable = postable(
                read,
                feedbackModes.effectivePlaces(workspace, read.practiceIds()),
                stoppedPractices.ofReview(workspace, reviewId));
        if (postable.results().isEmpty()) return new Silent(ReviewOutcome.NOT_ENABLED);
        var current = postable.decisions();
        var ended = reads.endedVersions(
                workspace,
                teamItem,
                current.stream().map(TeamDecisionReads.Head::versionId).toList());
        var itemReviews = reads.teamReviewsOf(workspace, team.teamId(), reviewId);
        var earlier = choices.earlier(workspace, team.teamId(), itemReviews).stream()
                .map(point -> new TeamChoices.Earlier(point.practiceId(), point.problemIdentity()))
                .toList();
        var memberNames = names(members);
        var fit = TeamSealPacket.fit(
                mapper,
                new TeamSealPacket.Input(
                        workspace,
                        team.teamId(),
                        reviewId,
                        sealedAt,
                        postable.results(),
                        postable.previous(),
                        current,
                        ended,
                        postable.guidance(),
                        memberNames,
                        practiceNames(practices, workspace, postable.results(), postable.previous())),
                earlier);
        if (!(fit instanceof TeamSealPacket.Fitted(var called, var ready, var candidates))) {
            return new Silent(ReviewOutcome.TOO_LARGE);
        }
        if (!attempts.recordBasis(lease, edges(called))) return new Lost();
        return new Packet(review, called, ready, candidates, memberNames);
    }

    /** What the read found, before the feedback settings choose what a post may show. */
    record Postable(
            List<SealedTeamResult> results,
            @Nullable PreviousTeamReview previous,
            List<TeamDecisionReads.Head> decisions,
            List<TeamGuidanceSince> guidance) {
        Postable {
            results = List.copyOf(results);
            decisions = List.copyOf(decisions);
            guidance = List.copyOf(guidance);
        }

        List<Long> practiceIds() {
            var ids = new ArrayList<Long>();
            results.forEach(row -> ids.add(row.result().candidate().practiceId()));
            if (previous != null)
                previous.results()
                        .forEach(row -> ids.add(row.result().candidate().practiceId()));
            decisions.forEach(decision -> ids.add(decision.practiceId()));
            guidance.forEach(revision -> ids.add(revision.practiceId()));
            return ids.stream().distinct().toList();
        }
    }

    /**
     * Only practices whose feedback may appear in a message that Hephaestus starts. An {@code ON_REQUEST} practice
     * keeps its results with the people who ask, and an {@code OFF} or stopped one shows nothing, so a seal post holds
     * none of their results, earlier results, decisions or guidance. A practice without places is off.
     *
     * @param stopped the practices that an admin stopped after the review was asked for, also when they were resumed
     */
    static Postable postable(Postable read, Map<Long, FeedbackPlaces> places, Set<Long> stopped) {
        Predicate<Long> posted = practice -> !stopped.contains(practice)
                && places.getOrDefault(practice, FeedbackPlaces.of(FeedbackMode.OFF))
                        .allowsUnasked(FeedbackDestination.CONVERSATION);
        var previous = read.previous();
        @Nullable PreviousTeamReview earlier = null;
        if (previous != null) {
            var rows = previous.results().stream()
                    .filter(row -> posted.test(row.result().candidate().practiceId()))
                    .toList();
            if (!rows.isEmpty()) earlier = new PreviousTeamReview(previous.reviewId(), previous.sealedAt(), rows);
        }
        return new Postable(
                read.results().stream()
                        .filter(row -> posted.test(row.result().candidate().practiceId()))
                        .toList(),
                earlier,
                read.decisions().stream()
                        .filter(decision -> posted.test(decision.practiceId()))
                        .toList(),
                read.guidance().stream()
                        .filter(revision -> posted.test(revision.practiceId()))
                        .toList());
    }

    private static List<BasisEdge> edges(TeamSealPacket packet) {
        return packet.sources().stream()
                .map(source -> new BasisEdge(source.kind(), source.id().toString(), source.revision(), source.at()))
                .toList();
    }

    /**
     * The name that each row's practice had when the review was made, by practice version. A version from before each
     * version needed a name gives its practice's slug.
     */
    static Map<Long, String> practiceNames(
            PracticeVersions practices,
            long workspace,
            List<SealedTeamResult> results,
            @Nullable PreviousTeamReview previous) {
        var versions = Stream.concat(results.stream(), previous == null ? Stream.empty() : previous.results().stream())
                .map(row -> row.result().candidate().practiceVersionId())
                .collect(Collectors.toSet());
        return practices.versions(workspace, versions).values().stream()
                .collect(Collectors.toMap(
                        VersionFacts::id,
                        version -> Objects.requireNonNullElse(version.title(), version.practiceSlug())));
    }

    /**
     * Every name that a current member goes by in the team's work: the account's display name, and each linked
     * provider's login and display name. Two reads, whatever the team's size.
     */
    TeamSealReply.MemberNames names(List<Long> members) {
        return names(members, accounts, identities, providers);
    }

    /** {@link #names(List)}, for another read of the team's members. */
    static TeamSealReply.MemberNames names(
            List<Long> members,
            AccountSummaryQuery accounts,
            AccountIdentityQuery identities,
            GitProviderRegistry providers) {
        var displayNames = new LinkedHashSet<String>();
        var logins = new LinkedHashSet<String>();
        accounts.findAllByIds(members).values().forEach(account -> displayNames.add(account.displayName()));
        var keys = identities.activeLinksForAccounts(members).values().stream()
                .flatMap(List::stream)
                .map(link -> new GitProviderRegistry.IdentityKey(
                        link.providerId(), link.providerUserKey(), link.providerTeamId()))
                .distinct()
                .toList();
        if (!keys.isEmpty()) {
            for (var profile : providers.profiles(keys).values()) {
                if (profile.login() != null) logins.add(profile.login());
                if (profile.displayName() != null) displayNames.add(profile.displayName());
            }
        }
        displayNames.removeIf(String::isBlank);
        logins.removeIf(String::isBlank);
        return new TeamSealReply.MemberNames(displayNames, logins);
    }
}
