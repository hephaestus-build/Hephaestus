package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.AnswerVote;
import de.tum.cit.aet.hephaestus.mentor.spi.AnswerVotes;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import de.tum.cit.aet.hephaestus.mentor.spi.VoteOutcome;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records a person's vote on one of the mentor's answers to them, in one transaction per call. It takes the locks in
 * the runtime's one order: the person-data write fence, the authority guards (the capture), then the answer message
 * {@code FOR SHARE}, then the vote row. A guard that a writer holds through every read of the capture changes nothing
 * and answers busy, which is no refusal. Only the answer's own person, with current access through the answer's own
 * place, records a vote.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class MentorAnswerVotes implements AnswerVotes {
    private static final Logger log = LoggerFactory.getLogger(MentorAnswerVotes.class);

    private final MentorAnswerVoteRepository votes;
    private final MentorAuthorization authorization;
    private final PersonDataWriteFence fence;
    private final OwnerScope owners;

    @Override
    @Transactional
    public VoteOutcome setFromSlack(
            UUID answerId, VerifiedActor voter, Binding binding, Audience audience, AnswerVote vote) {
        return slack(answerId, voter, binding, audience, vote);
    }

    @Override
    @Transactional
    public VoteOutcome clearFromSlack(UUID answerId, VerifiedActor voter, Binding binding, Audience audience) {
        return slack(answerId, voter, binding, audience, null);
    }

    @Override
    @Transactional
    public VoteOutcome setFromApp(UUID answerId, long verifiedAccountId, @Nullable Long mount, AnswerVote vote) {
        return app(answerId, verifiedAccountId, mount, vote);
    }

    @Override
    @Transactional
    public VoteOutcome clearFromApp(UUID answerId, long verifiedAccountId, @Nullable Long mount) {
        return app(answerId, verifiedAccountId, mount, null);
    }

    private VoteOutcome app(UUID answerId, long account, @Nullable Long mount, @Nullable AnswerVote vote) {
        if (!fence.holdForAccountWrite(account)) return refused(answerId, "account_not_writable");
        owners.ofJob(account);
        // The app audience names the answer's place by its id. The read takes no lock: the guards come first.
        Optional<UUID> place = votes.placeOf(account, answerId);
        if (place.isEmpty()) return refused(answerId, "no_answer");
        var audience = new Audience(Transport.APP, null, place.get().toString(), null);
        switch (authorization.captureApp(account, audience, mount)) {
            case MentorAuthorization.Capture.Busy _ -> {
                return busy(answerId);
            }
            case MentorAuthorization.Capture.Refused _ -> {
                return refused(answerId, "no_app_authority");
            }
            case MentorAuthorization.Capture.Stamped _ -> {}
        }
        Optional<MentorAnswerVoteRepository.Target> target = votes.lockTarget(account, answerId);
        if (target.isEmpty()) return refused(answerId, "no_answer");
        var answer = target.get();
        if (!answer.kind().equals(MentorMessage.Kind.ANSWER.name())) return refused(answerId, "not_an_answer");
        if (!answer.placeKind().equals(MentorPlace.Kind.APP.name())) return refused(answerId, "not_an_app_place");
        if (!Objects.equals(answer.workspaceId(), mount)) return refused(answerId, "another_mount");
        return record(account, answerId, vote);
    }

    private VoteOutcome slack(
            UUID answerId, VerifiedActor voter, Binding binding, Audience audience, @Nullable AnswerVote vote) {
        Long account = voter.linkedAccountId();
        if (account == null) return refused(answerId, "voter_not_linked");
        if (!fence.holdForAccountWrite(account)) return refused(answerId, "account_not_writable");
        owners.ofJob(account);
        switch (authorization.captureSlack(voter, binding, audience)) {
            case MentorAuthorization.Capture.Busy _ -> {
                return busy(answerId);
            }
            case MentorAuthorization.Capture.Refused _ -> {
                return refused(answerId, "no_slack_authority");
            }
            case MentorAuthorization.Capture.Stamped(var stamp) -> {
                if (stamp.accountId() != account) return refused(answerId, "no_slack_authority");
            }
        }
        Optional<MentorAnswerVoteRepository.Target> target = votes.lockTarget(account, answerId);
        if (target.isEmpty()) return refused(answerId, "no_answer");
        var answer = target.get();
        if (!answer.kind().equals(MentorMessage.Kind.ANSWER.name())) return refused(answerId, "not_an_answer");
        Optional<String> posted = votes.deliveredTs(account, answer.requestId());
        if (posted.isEmpty()) return refused(answerId, "not_delivered");
        if (!slackPlace(answer, binding, audience, posted.get())) return refused(answerId, "another_place");
        return record(account, answerId, vote);
    }

    /**
     * The interaction's audience is the answer's place. A top-level post that got replies reports its own ts as its
     * thread root, so that root still names the top level.
     */
    private static boolean slackPlace(
            MentorAnswerVoteRepository.Target answer, Binding binding, Audience audience, String postedTs) {
        if (audience.transport() != Transport.SLACK
                || !Objects.equals(audience.connectionId(), binding.connectionId())
                || !Objects.equals(answer.workspaceId(), binding.workspaceId())
                || !Objects.equals(answer.bindingId(), binding.connectionId())
                || !Objects.equals(answer.containerId(), audience.containerId())) return false;
        String root = postedTs.equals(audience.threadRoot()) ? null : audience.threadRoot();
        return answer.placeKind().equals(MentorPlace.Kind.SLACK_DM.name())
                ? root == null
                : answer.placeKind().equals(MentorPlace.Kind.SLACK_DM_THREAD.name())
                        && Objects.equals(answer.threadRoot(), root);
    }

    private VoteOutcome record(long account, UUID answerId, @Nullable AnswerVote vote) {
        if (vote == null) {
            var _ = votes.clear(account, answerId);
        } else {
            var _ = votes.set(account, answerId, vote.name());
        }
        return new VoteOutcome.Recorded(vote);
    }

    private static VoteOutcome busy(UUID answerId) {
        log.debug("A vote on answer {} found an authority guard held", answerId);
        return new VoteOutcome.Busy();
    }

    private static VoteOutcome refused(UUID answerId, String reason) {
        log.debug("A vote on answer {} was refused: {}", answerId, reason);
        return new VoteOutcome.Unavailable();
    }
}
