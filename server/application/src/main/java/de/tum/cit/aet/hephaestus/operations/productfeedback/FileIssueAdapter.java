package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.delivery.action.IssueActions;

import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionEnded;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRef;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.ActionVariants;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreFollowUp;
import de.tum.cit.aet.hephaestus.delivery.action.Wanted;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Writes one GitHub issue of a product-feedback report ({@link IssueActions#KIND}, {@link ReportIssues}). What the
 * action wants of the issue now is its {@link Wish}: file it, publish the report as it, move it to the private
 * repository, or remove what it shows.
 *
 * <p>Each issue body carries the marker that the action's key holds, so an attempt after one that may have reached
 * GitHub looks for the issue. While it finds none, it creates nothing: a complete read can still miss an issue that
 * GitHub just created. So a report does not become two issues, and one whose issue does not show up waits for an admin.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FileIssueAdapter implements ActionAdapter, RestoreFollowUp {
    private static final String WISH = "wish";
    private static final String BODY = "body";

    /** How long a GitHub write waits before it asks again whether Silent Mode still holds it. */
    static final Duration HELD_WAIT = Duration.ofMinutes(5);

    /** What an action wants of its issue. The payload names it, and holds its data. */
    sealed interface Wish {
        UUID feedbackId();
    }

    /**
     * One hand-over of a report's first issue.
     *
     * @param generation the report's hand-over; only the newest one may create
     * @param since the earliest time an issue of this report can have been created
     * @param issue what to file; {@code null} only looks for the issue of an earlier hand-over
     */
    record File(
            UUID feedbackId,
            int generation,
            ProductFeedbackIssues.Repository repository,
            Instant since,
            @Nullable IssueText issue)
            implements Wish {}

    record IssueText(String title, String body, @Nullable String type) {}

    /** A maintainer's {@code /publish} of a private issue, which {@link FollowService#publish} carries out. */
    record Publish(UUID feedbackId, Instant requestedAt) implements Wish {}

    /**
     * The reporter's move of a public issue to the private repository.
     *
     * @param since a time before the issue's last update there, so a read by its marker finds it
     */
    record Move(UUID feedbackId, ProductFeedbackIssues.Repository to, Instant since) implements Wish {}

    /** The removal of an erased report's issue, which {@link IssueRemoval#remove} carries out. */
    record Remove(UUID feedbackId) implements Wish {}

    private enum Kind {
        FILE(File.class),
        PUBLISH(Publish.class),
        MOVE(Move.class),
        REMOVE(Remove.class);

        private final Class<? extends Wish> type;

        Kind(Class<? extends Wish> type) {
            this.type = type;
        }

        static Kind of(Wish wish) {
            return switch (wish) {
                case File file -> FILE;
                case Publish publish -> PUBLISH;
                case Move move -> MOVE;
                case Remove remove -> REMOVE;
            };
        }
    }

    /** Where a restore check found the issue, for an attempt after the lift. */
    record FoundPlace(IssuePlace place) implements RestoreFollowUp.Data {}

    private final ProductFeedbackIssues issues;
    private final ProductFeedbackIssueUpdates updates;
    private final FilingService filing;
    private final FollowService follow;
    private final IssueRemoval removal;
    private final ReportIssues reports;
    private final DestinationSettings destinations;
    private final ObjectMapper mapper;

    static JsonNode payload(ObjectMapper mapper, Wish wish) {
        return mapper.createObjectNode().put(WISH, Kind.of(wish).name()).set(BODY, mapper.valueToTree(wish));
    }

    private Wish wish(JsonNode payload) {
        return mapper.treeToValue(
                payload.path(BODY), Kind.valueOf(payload.path(WISH).asString()).type);
    }

    @Override
    public ActionKind kind() {
        return IssueActions.KIND;
    }

    @Override
    public ActionVariants variants() {
        return ActionVariants.tagged(
                WISH,
                BODY,
                Map.of(
                        Kind.FILE.name(), File.class,
                        Kind.PUBLISH.name(), Publish.class,
                        Kind.MOVE.name(), Move.class,
                        Kind.REMOVE.name(), Remove.class));
    }

    /**
     * A filed issue is public or carries a mention only by the reporter's choice, so the create asks for it. A
     * withdrawn action routes a report that still waits for it again ({@link FilingService#ended}). {@link
     * FollowService#publish} passes its own check to the write that makes the report public, and a refused report still
     * gets the comment that says so. The reporter asked for a move or a removal, and nothing takes that back.
     */
    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return !(wish(payload) instanceof File file) || filing.mayFile(file.feedbackId(), file.generation());
    }

    /** Product feedback belongs to the instance, not to a workspace. */
    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        return InactiveWorkspace.ADAPTER_DECIDES;
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        return switch (wish(attempt.payload())) {
            case File file -> file(attempt, file);
            case Publish publish -> follow.publish(attempt, publish);
            case Move move -> move(attempt, move);
            case Remove remove -> removal.remove(attempt, remove.feedbackId());
        };
    }

    private ActionResult file(ActionAttempt attempt, File file) {
        boolean fenced = false;
        try {
            var repository = file.repository();
            var place = IssuePlace.in(repository, file.since());
            IssueText issue = file.issue();
            if (issue == null || mustLook(attempt)) {
                Optional<ProductFeedbackIssues.Issue> found =
                        issues.findByMarker(repository, file.feedbackId().toString(), file.since());
                if (found.isPresent()) return done(place.at(found.get()));
                if (issue == null) return new ActionResult.Cancelled(ActionStopReason.ABSENT);
                if (attempt.writeStarted()) return new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()));
            }
            if (repository.isPrivate() && !issues.isPrivate(repository).orElse(false)) {
                return new ActionResult.Failed(ActionStopReason.RECIPIENT_UNAVAILABLE);
            }
            String type = issue.type();
            if (type != null && !issues.issueTypes(repository).contains(type)) type = null;
            if (!attempt.fence().beginWrite(() -> reports.keep(attempt, place))) return new ActionResult.Abandoned();
            fenced = true;
            return done(place.at(issues.create(repository, issue.title(), issue.body(), type)));
        } catch (RuntimeException failed) {
            return afterFailure(attempt, fenced, failed);
        }
    }

    private ActionResult move(ActionAttempt attempt, Move move) {
        var place = Objects.requireNonNull(reports.place(attempt.readbackRef()), "A moved issue has a place");
        boolean fenced = false;
        try {
            if (!place.publicIssue()) return done(place);
            // An earlier attempt or an earlier request may have moved it: the issue keeps its marker in the private
            // repository. A move of one issue cannot make a second one, so it is sent again when the read finds none.
            var moved = findMoved(attempt.idempotencyKey(), move);
            if (moved.isPresent()) return done(moved.get());
            if (!attempt.fence().beginWrite(() -> reports.keep(attempt, place.moving())))
                return new ActionResult.Abandoned();
            fenced = true;
            return done(IssuePlace.in(move.to(), place.since()).at(updates.transfer(place.issue(), move.to())));
        } catch (RuntimeException failed) {
            var result = afterFailure(attempt, fenced, failed);
            // A refusal proves only that this attempt did not move the issue. An earlier write can still have moved it.
            if (fenced
                    && !attempt.writeStarted()
                    && (result instanceof ActionResult.Failed || result instanceof ActionResult.NotWritten)
                    && !reports.keep(attempt, place)) return new ActionResult.Abandoned();
            return result;
        }
    }

    private Optional<IssuePlace> findMoved(String key, Move move) {
        return issues.findByMarker(move.to(), IssueActionKeys.marker(key).toString(), move.since())
                .map(IssuePlace.in(move.to(), move.since())::at);
    }

    /**
     * Whether an earlier create may have reached GitHub. An action from before 1.0 can have lost its mark, so a later
     * attempt also looks. Only the mark decides that nothing is written.
     */
    private static boolean mustLook(ActionAttempt attempt) {
        return attempt.writeStarted() || attempt.lookFirst() || attempt.attempt() > 1;
    }

    /** What an attempt with one write says when GitHub did not answer it with an issue. */
    private static ActionResult afterFailure(ActionAttempt attempt, boolean fenced, RuntimeException failed) {
        return switch (failed) {
            // GitHub also refuses a move when an earlier one already took the issue away, and a refused look says
            // nothing about the earlier write. So with a mark the next attempt looks again.
            case ProductFeedbackIssues.Refused refused ->
                attempt.writeStarted()
                        ? new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()))
                        : new ActionResult.Failed(ActionStopReason.REJECTED);
            case ProductFeedbackIssues.Held held -> new ActionResult.NotWritten(HELD_WAIT);
            case ProductFeedbackIssues.Limited limited -> {
                // The executor waits until the limit ends. Before a write that spends no attempt.
                if (!fenced) throw limited;
                yield new ActionResult.NotWritten(ActionExecutor.waitAfter(limited, attempt.attempt()));
            }
            // GitHub may hold the write: the next attempt looks for the issue by its marker and does not write again.
            default ->
                fenced || attempt.writeStarted()
                        ? new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()))
                        : new ActionResult.Retry(ActionExecutor.backoff(attempt.attempt()));
        };
    }

    private ActionResult done(IssuePlace place) {
        return new ActionResult.Done(reports.stored(place));
    }

    @Override
    public CheckResult check(ActionCheck check) {
        return switch (wish(check.payload())) {
            case File file -> checkFile(check, file);
            case Publish publish -> follow.checkPublish(check, publish);
            case Move move -> checkMove(check, move);
            case Remove remove -> removal.check(check, remove.feedbackId());
        };
    }

    /**
     * Reads back the issue of a hand-over that a restore left live, by the report's marker. A public issue keeps that
     * marker when it moves to the private repository, so the check also reads there. An issue found there is recorded
     * where it is now, and the report is never filed public again. The check does not read the promotion marker. A
     * promoted report's private issue stays where it was filed, closed, so the first read finds it, and the filing
     * records that private issue. The follow-up then reads the {@code /publish} on it again, and {@link
     * FollowService#publish} finds the public issue by its promotion marker before it writes, so it records that issue
     * and creates none. When the report is erased first, the removal of the private issue leads to the public one
     * ({@link ReportIssues#addSuccessors}).
     *
     * <p>A read that finds nothing proves the issue absent only when no attempt before the restore started a create.
     */
    private CheckResult checkFile(ActionCheck check, File file) {
        String marker = file.feedbackId().toString();
        var filed = issues.findByMarker(file.repository(), marker, file.since());
        if (filed.isPresent())
            return found(IssuePlace.in(file.repository(), file.since()).at(filed.get()));
        var destination = destinations.current();
        if (file.repository().isPrivate() || destination.getPrivateRepository() == null) return nothingFound(check);
        // The app cannot reach the repository that may hold the moved issue, so its absence is not proved.
        var moved = destination.reachPrivateRepository(issues).orElse(null);
        if (moved == null) return new CheckResult.Unknown();
        return issues.findByMarker(moved, marker, file.since())
                .map(issue -> found(IssuePlace.in(moved, file.since()).at(issue)))
                .orElseGet(() -> nothingFound(check));
    }

    /**
     * Reads back a move that a restore left live: the issue keeps its marker in the private repository. When the read
     * finds none, the attempt after the lift sends the move, also after a possible write. A publication from before 1.0
     * can carry the marker that all publications of the report shared. A copy with that marker can be this issue or an
     * earlier one, so it proves nothing.
     */
    private CheckResult checkMove(ActionCheck check, Move move) {
        var moved = findMoved(check.idempotencyKey(), move);
        if (moved.isPresent()) return found(moved.get());
        String shared = IssueRenderer.earlierPromotionMarker(move.feedbackId()).toString();
        return !IssueActionKeys.marker(check.idempotencyKey()).equals(move.feedbackId())
                        && issues.findByMarker(move.to(), shared, move.since()).isPresent()
                ? new CheckResult.Unprovable(ActionStopReason.WRITE_UNCONFIRMED.name())
                : new CheckResult.Absent();
    }

    private CheckResult found(IssuePlace place) {
        return new CheckResult.Found(reports.stored(place));
    }

    /** What a complete read without the marker says about a hand-over, which creates once. */
    private static CheckResult nothingFound(ActionCheck check) {
        return check.mayHaveWritten()
                ? new CheckResult.Unprovable(ActionStopReason.WRITE_UNCONFIRMED.name())
                : new CheckResult.Absent();
    }

    @Override
    public void apply(ActionCheck check, RestoreFollowUp.Data data) {
        var place = ((FoundPlace) data).place();
        reports.keep(check, place);
        if (wish(check.payload()) instanceof Remove remove) reports.addSuccessors(remove.feedbackId(), place);
    }

    /** Locks the report's filing, before the outbox locks its action to end it. An erased report has none. */
    @Override
    public void holdOwner(ActionRef action) {
        reports.reportOf(action.id()).ifPresent(filing::hold);
    }

    /**
     * Records the end in the report's filing. The end of the first issue's filing, a publication and a move differ in
     * what the filing waits for, because an ended action no longer has its payload.
     */
    @Override
    public void ended(ActionEnded ended) {
        if (ended.wanted() == Wanted.GONE) {
            removal.ended(ended);
            return;
        }
        UUID report = reports.reportOf(ended.id()).orElseThrow();
        var place = ended.state() == ActionState.DONE ? reports.place(ended.readbackRef()) : null;
        boolean first = IssueActionKeys.marker(ended.idempotencyKey()).equals(report);
        if (first && filing.ended(report, ended, place)) return;
        // A move ends with a private place. A publication that turned out to be made private does too, and its command
        // goes on with that issue.
        if (place != null && !place.publicIssue()) filing.madePrivate(report, place);
        else follow.publishEnded(report);
    }
}
