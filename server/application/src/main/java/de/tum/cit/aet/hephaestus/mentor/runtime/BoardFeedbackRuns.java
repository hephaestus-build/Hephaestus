package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.spi.ConversationContextShare;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.aimodels.runtime.TextCallbacks;
import de.tum.cit.aet.hephaestus.aimodels.runtime.WorkspaceTextErasures;
import de.tum.cit.aet.hephaestus.aimodels.runtime.WorkspaceTexts;
import de.tum.cit.aet.hephaestus.mentor.board.BoardFeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.feedback.BoardFeedbackDue;
import de.tum.cit.aet.hephaestus.mentor.feedback.OpenBoardFeedback;
import de.tum.cit.aet.hephaestus.mentor.review.board.BoardFeedbackPacket;
import de.tum.cit.aet.hephaestus.mentor.review.board.BoardFeedbackRead;
import de.tum.cit.aet.hephaestus.mentor.review.board.BoardFeedbackReply;
import de.tum.cit.aet.hephaestus.mentor.review.board.BoardSilence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardTextRun;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.ClassPathResource;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Writes the feedback of a board review with one text run of the runtime. The open record of the review is the state:
 * a run whose review has no open record changes nothing. The answer is stored only if the board still reads as the model
 * read it. Each end erases its run.
 *
 * <p>Lock order: the context of the workspace, the workspace and the person who asked, the review, then its record.
 */
@Slf4j
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class BoardFeedbackRuns implements WorkspaceTexts {
    static final String SYSTEM = resource("mentor/board-feedback.md");

    private static final Duration RUN = Duration.ofMinutes(20);

    /** Longer than all runs of a review together. */
    static final Duration OVERDUE = Duration.ofHours(1);

    /** The ends after which the same question can get a good answer. */
    private static final Set<BoardSilence> AGAIN = Set.of(
            BoardSilence.SOURCES_CHANGED,
            BoardSilence.ANSWER_INVALID,
            BoardSilence.OUTPUT_LIMIT,
            BoardSilence.MODEL_FAILED,
            BoardSilence.TIMED_OUT);

    private final OwnerScope owners;
    private final ConversationContextShare context;
    private final Members members;
    private final Workspaces workspaces;
    private final ReviewProducerPin reviews;
    private final BoardReviewRequesters requesters;
    private final ReviewSnapshotQuery snapshots;
    private final OpenBoardFeedback open;
    private final BoardFeedbackPort records;
    private final BoardFeedbackStore store;
    private final BoardFeedbackRead reads;
    private final Results results;
    private final RunModelRoutes routes;
    private final RuntimePayments payments;
    private final RuntimeClient runtime;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final Clock clock;

    /** @param requester the person who asked, for whom a model is chosen */
    private record Admitted(long requester, ServingAnswer.Go go) {}

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void start(BoardFeedbackDue due) {
        long workspace = due.workspaceId();
        var run = new BoardTextRun(due.reviewId(), due.attempt());
        var packet = transactions.execute(_ -> {
            var admitted = hold(workspace, run.reviewId());
            if (!open(workspace, run.reviewId())) return null;
            return switch (admitted == null ? refused() : read(workspace, run.reviewId())) {
                case BoardFeedbackRead.Found found -> found.packet();
                case BoardFeedbackRead.Silent silent -> {
                    records.withheld(workspace, run.reviewId(), silent.reason());
                    yield null;
                }
            };
        });
        if (packet == null) return;
        var reply = runtime.startText(
                workspace, run.id(), SYSTEM, packet.text(), clock.instant().plus(RUN));
        // The run exists already, or an erase came first.
        if (Set.of("conflict", "gone").contains(reply.path("reason").asString(""))) return;
        if (!reply.path("ok").asBoolean(false))
            throw new IllegalStateException("The runtime refused the feedback of a board review.");
    }

    @Override
    public TextCallbacks of(long workspace) {
        return new Texts(workspace);
    }

    private final class Texts implements TextCallbacks {
        private final long workspace;

        Texts(long workspace) {
            this.workspace = workspace;
        }

        @Override
        public JsonNode reserve(Call call, String role, int maxInput) {
            return paid(
                    call,
                    route -> payments.reserve(
                            attempt(call),
                            route,
                            new RuntimePayments.Question("board-feedback", role, maxInput, false, false, null)));
        }

        @Override
        public JsonNode dispatch(Call call, String lease) {
            return paid(call, route -> payments.dispatch(attempt(call), route, lease));
        }

        private JsonNode paid(Call call, Function<ModelRoute, JsonNode> charge) {
            var review = BoardTextRun.parse(call.run()).reviewId();
            return held(() -> {
                var admitted = hold(workspace, review);
                if (admitted == null || !open(workspace, review)) throw new IllegalArgumentException("denied");
                return charge.apply(routes.route(workspace, RunModelUse.PRACTICE_REVIEW, admitted.requester())
                        .filter(route -> admitted.go().models().contains(route.tier()))
                        .orElseThrow(() -> new IllegalArgumentException("unbound")));
            });
        }

        /** A late bill is still due, also after the person who asked left. */
        @Override
        public JsonNode settle(Call call, JsonNode body, String digest) {
            var attempt = attempt(call);
            return held(() -> {
                owners.ofWorkspaceJob(workspace);
                var _ = reviews.holdBoardReview(workspace, attempt.run());
                return payments.settle(attempt, body, digest);
            });
        }

        @Override
        public void ended(String run, String asked, @Nullable String answer, @Nullable String reason) {
            var text = BoardTextRun.parse(run);
            transactions.executeWithoutResult(_ -> {
                var admitted = hold(workspace, text.reviewId());
                events.publishEvent(new WorkspaceTextErasures.Erase(workspace, run));
                payments.stopWaiting(workspace, text.reviewId());
                if (!open(workspace, text.reviewId())) return;
                if (admitted == null) records.withheld(workspace, text.reviewId(), BoardSilence.NOT_ADMITTED);
                else if (answer == null) silent(text, silence(reason), Objects.requireNonNull(reason));
                else answered(text, asked, answer);
            });
        }

        private void answered(BoardTextRun run, String asked, String answer) {
            var review = run.reviewId();
            switch (read(workspace, review)) {
                case BoardFeedbackRead.Silent silent -> records.withheld(workspace, review, silent.reason());
                case BoardFeedbackRead.Found(long board, var packet) -> {
                    if (!CanonicalDigest.sha256Hex(SYSTEM + "\n" + packet.text())
                                    .equals(asked)
                            || !stands(packet)) {
                        silent(run, BoardSilence.SOURCES_CHANGED, "SOURCES_CHANGED");
                        return;
                    }
                    switch (BoardFeedbackReply.check(json, answer, packet.citable())) {
                        case BoardFeedbackReply.Refused refused ->
                            silent(run, BoardSilence.ANSWER_INVALID, refused.name());
                        case BoardFeedbackReply.Accepted accepted -> {
                            records.delivered(workspace, review);
                            store.write(packet.post(workspace, board, review, request(run), accepted));
                        }
                    }
                }
            }
        }

        /** Holds the rows until the transaction ends, so none is marked incorrect or deleted before the text is stored. */
        private boolean stands(BoardFeedbackPacket packet) {
            return results.holdForBoard(workspace, packet.versions(), packet.results(), Set.of()).values().stream()
                    .allMatch(Results.Held::hasUnmarkedText);
        }

        private void silent(BoardTextRun run, BoardSilence silence, String code) {
            boolean again = run.attempt() < BoardTextRun.ATTEMPTS && AGAIN.contains(silence);
            if (again) events.publishEvent(new BoardFeedbackDue(workspace, run.reviewId(), run.attempt() + 1));
            else records.withheld(workspace, run.reviewId(), silence);
            log.atWarn()
                    .addKeyValue("event.name", "mentor.review.board_feedback_failed")
                    .addKeyValue("workspace.id", workspace)
                    .addKeyValue("review.id", run.reviewId())
                    .addKeyValue("reason", code)
                    .log(again ? "Board feedback failed and starts again" : "Board feedback failed");
        }

        private RuntimePayments.Attempt attempt(Call call) {
            var review = BoardTextRun.parse(call.run()).reviewId();
            return new RuntimePayments.Attempt(
                    workspace, review, review, call.call(), call.attempt(), call.inputDigest());
        }
    }

    /** Ends the feedback that no run ended in time, for example because the runtime lost the run. */
    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
    @SchedulerLock(name = "board-feedback-overdue", lockAtMostFor = "PT5M", lockAtLeastFor = "PT10S")
    @WorkspaceAgnostic("Feedback is overdue by the clock in every workspace; each ends inside its own workspace")
    public void endOverdue() {
        var before = clock.instant().minus(OVERDUE);
        for (long workspace : workspaces.allIds()) {
            List<UUID> overdue = held(() -> {
                owners.ofWorkspaceJob(workspace);
                return open.dueSince(workspace, before);
            });
            for (var review : overdue)
                transactions.executeWithoutResult(_ -> {
                    owners.ofWorkspaceJob(workspace);
                    if (reviews.holdBoardReview(workspace, review).isEmpty() || !open(workspace, review)) return;
                    records.withheld(workspace, review, BoardSilence.TIMED_OUT);
                    BoardTextRun.of(review)
                            .forEach(run -> events.publishEvent(new WorkspaceTextErasures.Erase(workspace, run.id())));
                });
        }
    }

    /**
     * Holds the review and what the access to its board rests on until the transaction ends.
     *
     * @return null when the workspace, or the person who asked, no longer permits it
     * @throws IllegalStateException when this cannot be told now, so the caller asks again
     */
    private @Nullable Admitted hold(long workspace, UUID review) {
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
        var held = reviews.holdBoardReview(workspace, review).orElse(null);
        if (held == null || requester == null || !(answer instanceof ServingAnswer.Go go)) return null;
        if (!requester.equals(held.requestedBy())) throw new IllegalStateException("The person who asked changed");
        return new Admitted(requester, go);
    }

    private boolean open(long workspace, UUID review) {
        return !open.among(workspace, Set.of(review)).isEmpty();
    }

    private BoardFeedbackRead.Read read(long workspace, UUID review) {
        var facts = snapshots.audienceFacts(workspace, review).orElse(null);
        // The board was removed, and its results go with it.
        if (facts == null) return new BoardFeedbackRead.Silent(BoardSilence.NOTHING_TO_SAY);
        return reads.read(workspace, facts.item().sourceId(), review);
    }

    /** What the stored feedback keeps of the run that wrote it. */
    private static UUID request(BoardTextRun run) {
        return UUID.nameUUIDFromBytes(run.id().getBytes(StandardCharsets.UTF_8));
    }

    private static BoardFeedbackRead.Read refused() {
        return new BoardFeedbackRead.Silent(BoardSilence.NOT_ADMITTED);
    }

    private <T> T held(Supplier<T> work) {
        return Objects.requireNonNull(transactions.execute(_ -> work.get()));
    }

    private static BoardSilence silence(@Nullable String reason) {
        return switch (reason) {
            case "BUDGET_REACHED" -> BoardSilence.BUDGET_REACHED;
            case "MODEL_UNBOUND" -> BoardSilence.MODEL_UNAVAILABLE;
            case "ANSWER_TOO_LONG" -> BoardSilence.OUTPUT_LIMIT;
            case "INVALID_ANSWER" -> BoardSilence.ANSWER_INVALID;
            case "TIME_LIMIT" -> BoardSilence.TIMED_OUT;
            case null, default -> BoardSilence.MODEL_FAILED;
        };
    }

    private static String resource(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException missing) {
            throw new UncheckedIOException(missing);
        }
    }
}
