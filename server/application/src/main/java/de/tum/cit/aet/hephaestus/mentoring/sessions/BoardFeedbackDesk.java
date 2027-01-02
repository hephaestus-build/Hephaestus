package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.ai.models.spi.ConversationContextShare;
import de.tum.cit.aet.hephaestus.mentoring.conversations.board.BoardFeedbackStore;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.BoardFeedbackDoor;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.OpenBoardFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardFeedbackPacket;
import de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardFeedbackRead;
import de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardFeedbackReply;
import de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardSilence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Checks;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ApprovedBoardReviews;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.BoardReviewRequesters;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gives the shared session of a board what it needs for the feedback, and stores what the session decides. The open
 * record of a review is the state: a review without one gets no feedback any more. The words are stored only if the
 * board still reads as the session read it.
 *
 * <p>Lock order: the context of the workspace, the workspace and the person who asked, the review, then its record.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class BoardFeedbackDesk implements BoardFeedbackDoor {
    private static final String RULES = resource("mentoring/board-feedback.md");

    private final OwnerScope owners;
    private final ConversationContextShare context;
    private final Members members;
    private final ApprovedBoardReviews reviews;
    private final BoardReviewRequesters requesters;
    private final OpenBoardFeedback open;
    private final BoardFeedbackPort records;
    private final BoardFeedbackStore store;
    private final BoardFeedbackRead reads;
    private final Checks checks;
    private final Clock clock;

    /**
     * For whom the session of this item works. The words of a board belong to the person who asked for its review, so
     * the choice of that person decides whether a model reads them, and which.
     *
     * @return empty when the item is no board, and then the session works for nobody
     */
    Optional<BoardReviewRequesters.Requester> requester(long workspaceId, long itemId) {
        var all = requesters.ofBoard(workspaceId, itemId);
        if (all.isEmpty()) return Optional.empty();
        var waiting = oldestWaiting(workspaceId, all);
        var review = waiting == null ? all.getFirst() : waiting;
        return Optional.of(requesters
                .requesterOf(workspaceId, review)
                .orElseGet(() -> new BoardReviewRequesters.Requester(null, false)));
    }

    @Override
    @Transactional
    public @Nullable Waiting waiting(long workspaceId, long itemId) {
        while (true) {
            var review = oldestWaiting(workspaceId, requesters.ofBoard(workspaceId, itemId));
            if (review == null) return null;
            var held = hold(workspaceId, review);
            if (!isOpen(workspaceId, review)) continue;
            switch (read(workspaceId, review, held)) {
                case BoardFeedbackRead.Silent silent -> records.withheld(workspaceId, review, silent.reason());
                case BoardFeedbackRead.Found found -> {
                    return new Waiting(review, RULES, found.packet().text(), seen(found.packet()));
                }
            }
        }
    }

    @Override
    @Transactional
    public Answer write(long workspaceId, long itemId, Words words) {
        var review = words.review();
        if (!requesters.ofBoard(workspaceId, itemId).contains(review)) return Answer.NOT_WAITING;
        var held = hold(workspaceId, review);
        if (!isOpen(workspaceId, review)) return Answer.NOT_WAITING;
        return switch (read(workspaceId, review, held)) {
            case BoardFeedbackRead.Silent silent -> {
                records.withheld(workspaceId, review, silent.reason());
                yield Answer.NOT_WAITING;
            }
            case BoardFeedbackRead.Found(long board, var packet) -> {
                if (!seen(packet).equals(words.seen()) || !stands(workspaceId, packet)) yield Answer.CHANGED;
                yield switch (BoardFeedbackReply.check(words.body(), words.citations(), packet.citable())) {
                    case BoardFeedbackReply.Refused refused ->
                        switch (refused) {
                            case TEXT_INVALID -> Answer.TEXT_INVALID;
                            case NO_CITATION -> Answer.NO_CITATION;
                            case UNKNOWN_CITATION -> Answer.UNKNOWN_CITATION;
                            case GRADE_WORD -> Answer.GRADE_WORD;
                        };
                    case BoardFeedbackReply.Accepted accepted -> {
                        records.delivered(workspaceId, review);
                        store.write(packet.post(workspaceId, board, review, words.request(), accepted));
                        yield Answer.DONE;
                    }
                };
            }
        };
    }

    @Override
    @Transactional
    public Answer leave(long workspaceId, long itemId, UUID review) {
        if (!requesters.ofBoard(workspaceId, itemId).contains(review)) return Answer.NOT_WAITING;
        var held = hold(workspaceId, review);
        if (!isOpen(workspaceId, review)) return Answer.NOT_WAITING;
        records.withheld(workspaceId, review, held == null ? BoardSilence.NOT_ADMITTED : BoardSilence.LEFT);
        return Answer.DONE;
    }

    private @Nullable UUID oldestWaiting(long workspaceId, List<UUID> newestFirst) {
        var waiting = open.among(workspaceId, newestFirst);
        return newestFirst.reversed().stream()
                .filter(waiting::contains)
                .findFirst()
                .orElse(null);
    }

    /**
     * Holds the review and what the access to its board rests on until the transaction ends.
     *
     * @return null when the workspace, or the person who asked, no longer permits it
     * @throws IllegalStateException when this cannot be told now, so the caller asks again
     */
    private ApprovedBoardReviews.@Nullable BoardReview hold(long workspace, UUID review) {
        if (!context.tryShare(workspace)) throw new IllegalStateException("The workspace is busy");
        owners.ofWorkspaceJob(workspace);
        var requester = requesters
                .requesterOf(workspace, review)
                .filter(BoardReviewRequesters.Requester::current)
                .map(BoardReviewRequesters.Requester::accountId)
                .orElse(null);
        var answer = requester == null
                ? null
                : members.mayServeHeld(new Members.Work(
                        workspace, new Members.Board(requester), ServingUse.STARTED_REVIEW, clock.instant()));
        if (answer instanceof ServingAnswer.Wait) throw new IllegalStateException("The workspace is busy or paused");
        var held = reviews.hold(workspace, review).orElse(null);
        if (held == null || requester == null || !(answer instanceof ServingAnswer.Go)) return null;
        if (!requester.equals(held.requestedBy())) throw new IllegalStateException("The person who asked changed");
        return held;
    }

    private boolean isOpen(long workspace, UUID review) {
        return !open.among(workspace, Set.of(review)).isEmpty();
    }

    private BoardFeedbackRead.Read read(long workspace, UUID review, ApprovedBoardReviews.@Nullable BoardReview held) {
        if (held == null) return new BoardFeedbackRead.Silent(BoardSilence.NOT_ADMITTED);
        // The board was removed, and its checks go with it.
        if (held.board() == null) return new BoardFeedbackRead.Silent(BoardSilence.NOTHING_TO_SAY);
        return reads.read(workspace, held.board(), review);
    }

    /** Holds the rows until the transaction ends, so none is marked incorrect or deleted before the text is stored. */
    private boolean stands(long workspace, BoardFeedbackPacket packet) {
        return checks.holdForBoard(workspace, packet.versions(), packet.checks(), Set.of()).values().stream()
                .allMatch(Checks.Held::hasUnmarkedText);
    }

    private static String seen(BoardFeedbackPacket packet) {
        return CanonicalDigest.sha256Hex(packet.text());
    }

    private static String resource(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException missing) {
            throw new UncheckedIOException(missing);
        }
    }
}
