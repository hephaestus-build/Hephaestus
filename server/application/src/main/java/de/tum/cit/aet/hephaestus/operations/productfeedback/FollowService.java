package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionCheck;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.CheckResult;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.notifications.delivery.reports.ProductFeedbackUpdatedEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Follows filed issues by polling, so product feedback stays out of the workspace webhook path. It tells the reporter
 * when the issue changes, and it handles a maintainer's {@code /publish} on a private issue.
 */
@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("Instance-level product feedback; it belongs to no workspace")
class FollowService {
    private static final Logger log = LoggerFactory.getLogger(FollowService.class);
    static final Duration PRIVATE_INTERVAL = Duration.ofMinutes(5);
    static final Duration PUBLIC_INTERVAL = Duration.ofMinutes(30);
    private static final Set<String> MAY_PUBLISH = Set.of("write", "admin");
    /** How long a {@code /publish} waits while filing is paused. */
    private static final Duration PAUSED_WAIT = Duration.ofMinutes(1);

    private final ProductFeedbackFilingRepository filings;
    private final ProductFeedbackRepository feedback;
    private final DestinationSettings destinations;
    private final ProductFeedbackIssues issues;
    private final ProductFeedbackIssueUpdates updates;
    private final RoutingService routing;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;
    private final ProductFeedbackMeters meters;
    private final FileIssueQueue queue;
    private final ReportIssues reports;
    private final Clock clock;

    FollowService(
            ProductFeedbackFilingRepository filings,
            ProductFeedbackRepository feedback,
            DestinationSettings destinations,
            ProductFeedbackIssues issues,
            ProductFeedbackIssueUpdates updates,
            RoutingService routing,
            ApplicationEventPublisher events,
            TransactionTemplate transactions,
            ProductFeedbackMeters meters,
            FileIssueQueue queue,
            ReportIssues reports,
            Clock clock) {
        this.filings = filings;
        this.feedback = feedback;
        this.destinations = destinations;
        this.issues = issues;
        this.updates = updates;
        this.routing = routing;
        this.events = events;
        this.transactions = transactions;
        this.meters = meters;
        this.queue = queue;
        this.reports = reports;
        this.clock = clock;
    }

    @OrganizationJob
    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT90S")
    @SchedulerLock(name = "product-feedback-follow", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    void followDue() {
        Instant now = clock.instant();
        List<ProductFeedbackFiling> due =
                filings.dueForFollowUp(now.minus(PRIVATE_INTERVAL), now.minus(PUBLIC_INTERVAL));
        if (due.isEmpty()) return;
        Map<UUID, IssuePlace> places = reports.current(
                due.stream().map(ProductFeedbackFiling::getFeedbackId).toList());
        List<String> nodes = places.values().stream()
                .map(IssuePlace::node)
                .filter(Objects::nonNull)
                .toList();
        Map<String, ProductFeedbackIssues.IssueState> states = new HashMap<>();
        try {
            if (!nodes.isEmpty()) for (var state : updates.states(nodes)) states.put(state.nodeId(), state);
        } catch (RuntimeException failed) {
            meters.step("follow", "failed");
            log.warn(
                    "Product feedback follow-up failed: error={}",
                    failed.getClass().getSimpleName());
            return;
        }
        for (ProductFeedbackFiling row : due) {
            UUID id = row.getFeedbackId();
            String node = node(places.get(id));
            transactions.executeWithoutResult(status -> filings.lock(id)
                    .filter(filing -> filing.getState() == FilingState.HANDED_OVER)
                    .ifPresent(filing -> {
                        // The report can have another issue since the read.
                        var place = reports.current(id).orElse(null);
                        if (Objects.equals(node(place), node)) apply(filing, place, states.get(node));
                    }));
        }
        meters.step("follow", "ok");
    }

    private static @Nullable String node(@Nullable IssuePlace place) {
        return place == null ? null : place.node();
    }

    private void apply(
            ProductFeedbackFiling filing,
            @Nullable IssuePlace place,
            ProductFeedbackIssues.@Nullable IssueState state) {
        Instant now = clock.instant();
        filing.setFollowedAt(now);
        if (place == null || state == null) return;
        ProductFeedback report = feedback.findById(filing.getFeedbackId()).orElseThrow();
        long seen = filing.getLastCommentId() == null ? 0 : filing.getLastCommentId();
        boolean commented = false;
        long newest = seen;
        for (var comment : state.comments()) {
            if (comment.id() <= seen) continue;
            newest = Math.max(newest, comment.id());
            if (comment.byApp()) continue;
            if (!filing.publicRoute()
                    && comment.body().strip().toLowerCase(Locale.ROOT).startsWith("/publish")) {
                // Recorded before anything acts on it, so the cursor and the command commit together.
                if (filing.getPublishRequestedBy() == null && publish(filing, report, state.nodeId(), now)) {
                    filing.setPublishRequestedBy(comment.authorLogin());
                    filing.setPublishRequestedAt(now);
                }
            } else if (filing.publicRoute()) {
                commented = true;
            }
        }
        filing.setLastCommentId(newest == 0 ? null : newest);
        String url = Objects.requireNonNull(place.url());
        if (commented) notify(filing, report, ProductFeedbackUpdatedEvent.Kind.COMMENTED, url, now);
        boolean wasOpen = !Boolean.FALSE.equals(filing.getIssueOpen());
        if (wasOpen && !state.open()) {
            String reason = state.stateReason() == null
                    ? "completed"
                    : state.stateReason().toLowerCase(Locale.ROOT);
            var kind = switch (reason) {
                case "not_planned" -> ProductFeedbackUpdatedEvent.Kind.CLOSED_NOT_PLANNED;
                case "duplicate" -> ProductFeedbackUpdatedEvent.Kind.DUPLICATE;
                default -> ProductFeedbackUpdatedEvent.Kind.CLOSED_COMPLETED;
            };
            notify(filing, report, kind, url, now);
            filing.setIssueStateReason(reason);
        } else if (!wasOpen && state.open()) {
            notify(filing, report, ProductFeedbackUpdatedEvent.Kind.REOPENED, url, now);
            filing.setIssueStateReason(null);
        }
        filing.setIssueOpen(state.open());
        filing.setUpdatedAt(now);
    }

    /** Queues the publication of the private issue; false when it cannot be asked for again. */
    private boolean publish(ProductFeedbackFiling filing, ProductFeedback report, String privateNode, Instant asked) {
        return queue.publish(
                filing.getFeedbackId(),
                privateNode,
                asked,
                report.getAccountId(),
                Objects.requireNonNull(report.getCreatedAt()));
    }

    private void notify(
            ProductFeedbackFiling filing,
            ProductFeedback report,
            ProductFeedbackUpdatedEvent.Kind kind,
            String url,
            Instant now) {
        boolean isPublic = filing.publicRoute();
        events.publishEvent(new ProductFeedbackUpdatedEvent(
                filing.getFeedbackId(), report.getAccountId(), kind, isPublic ? url : null, isPublic, now));
    }

    /**
     * A {@code /publish}, as one attempt or one restore check knows it.
     *
     * @param marker the marker of the public issue. It derives from the private issue that the command publishes
     * @param kept the place that the action kept: where an earlier attempt may have created the issue
     */
    private record Command(
            UUID report,
            UUID marker,
            Instant requestedAt,
            @Nullable IssuePlace kept) {
        /** The recipient of an earlier create. Its id finds it also after a rename. */
        ProductFeedbackIssues.@Nullable Repository recipient() {
            return kept == null || kept.repositoryId() == null ? null : kept.home();
        }

        /** The earliest time a publication of the report can have changed its issue. */
        Instant since(ProductFeedbackFiling filing) {
            return kept != null ? kept.since() : promotionSince(filing, requestedAt);
        }
    }

    private Command command(String key, @Nullable String place, FileIssueAdapter.Publish publish) {
        return new Command(
                publish.feedbackId(), IssueActionKeys.marker(key), publish.requestedAt(), reports.place(place));
    }

    /**
     * Publishes a private report as a new public issue, as one attempt of that issue's action ({@link
     * FileIssueAdapter}). The commenter needs write access on both repositories, read live; the reporter must have
     * allowed public; and the report needs a model draft. The command never overrides consent, security, the risk latch
     * or abuse.
     *
     * <p>Every attempt first looks for an earlier publication by its promotion marker, from the filing's first attempt
     * on: a restore can lose the action's place and the command, but not the issue on GitHub. A public issue found so is
     * recorded, and none is created. When an earlier attempt may have created the issue and the read does not find it,
     * nothing is written: the next attempt looks again. The last one releases the command for a new {@code /publish},
     * which looks there first.
     *
     * <p>The marker derives from the private issue that the promotion publishes, so an issue found in the private
     * destination is one that the filing does not know: a restore lost its publication and the reporter's move to
     * private. The filing takes that issue and the reporter's choice, as the move did, and the command goes on with it,
     * so it refuses. An issue that {@code /publish} created before 1.0 carries the report's earlier marker, which only
     * the public recipient is read for.
     *
     * <p>The filing takes the public issue before the private one gets its comment and is closed ({@link #finish}).
     * Pause holds back a new publication, but not that rest.
     */
    ActionResult publish(ActionAttempt attempt, FileIssueAdapter.Publish publish) {
        var command = command(attempt.idempotencyKey(), attempt.readbackRef(), publish);
        var open = transactions.execute(status -> openFollowUp(command));
        if (open == null && destinations.current().isPaused()) return new ActionResult.Defer(PAUSED_WAIT);
        return switch (open == null ? place(attempt, command) : open) {
            case Ended ended -> ended.result();
            case FollowUp followUp -> finish(attempt, command, followUp);
        };
    }

    /** What an attempt does after it decided where the public issue is. */
    private sealed interface Step {}

    private record Ended(ActionResult result) implements Step {}

    /**
     * The report is public, and its private issue still needs the comment and the close.
     *
     * @param fenced this attempt already recorded that it writes
     */
    private record FollowUp(IssuePlace privateIssue, IssuePlace published, boolean fenced) implements Step {
        String text() {
            return "Published as " + published.repository() + "#" + published.number() + ".";
        }
    }

    /** The rest of a publication that an earlier attempt recorded: the command stays open until it is written. */
    private @Nullable FollowUp openFollowUp(Command command) {
        var published = command.kept();
        if (published == null || published.number() == null) return null;
        return filings.findById(command.report())
                .filter(filing -> filing.getState() == FilingState.HANDED_OVER
                        && filing.publicRoute()
                        && filing.getPublishRequestedBy() != null)
                .flatMap(filing -> reports.source(command.report(), command.marker()))
                .map(privateIssue -> new FollowUp(privateIssue, published, false))
                .orElse(null);
    }

    /** Finds or creates the public issue and records it, or refuses the command with a comment on the private issue. */
    private Step place(ActionAttempt attempt, Command command) {
        boolean fenced = false;
        try {
            var resolved = resolve(command);
            var plan = transactions.execute(status -> plan(command, resolved));
            if (plan == null) return new Ended(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
            var publicRepository = plan.publicRepository();
            String refusal = plan.refusal();
            // Only a create keeps a place, so with a mark and a place an earlier create may have reached GitHub.
            // A mark without a place is from a refusal's comment.
            boolean frozen = command.recipient() != null;
            boolean mayExist = attempt.writeStarted() && frozen;
            IssuePlace earlier = null;
            try {
                earlier = findPromotion(command, publicRepository, plan.since());
            } catch (PrivateDestinationUnreachable unreachable) {
                // A refusal writes nothing public, so it needs no proof that the private destination holds no move.
                if (mayExist || (refusal == null && attempt.attempt() < FilingService.MAX_ATTEMPTS)) throw unreachable;
                if (refusal == null) refusal = PRIVATE_UNREACHABLE;
            }
            if (earlier != null) return record(attempt, command, plan, earlier, false);
            if (mayExist) return new Ended(new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt())));
            if (refusal == null
                    && (!MAY_PUBLISH.contains(
                                    updates.permission(Objects.requireNonNull(publicRepository), plan.login()))
                            || !MAY_PUBLISH.contains(
                                    updates.permission(plan.issue().home(), plan.login())))) {
                refusal = "Only someone with write access to both repositories can publish this report.";
            }
            if (refusal != null || publicRepository == null) {
                // The read found no publication, so the mark of this comment must not read as one of a create.
                if (!(frozen
                        ? attempt.fence().beginWrite(() -> reports.keep(attempt, null))
                        : attempt.fence().beginWrite())) return new Ended(new ActionResult.Abandoned());
                fenced = true;
                comment(command, plan.issue(), Objects.requireNonNull(refusal));
                meters.promotion("refused");
                return new Ended(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
            }
            var place = IssuePlace.in(publicRepository, plan.since());
            String type = issues.issueTypes(publicRepository).contains(plan.type()) ? plan.type() : null;
            var refused = new AtomicBoolean();
            boolean begun = attempt.fence().beginWrite(() -> {
                // The same decision again, under the report's lock: GitHub answered several reads since the plan.
                var now = plan(command, resolved);
                refused.set(now == null || now.refusal() != null);
                return !refused.get() && reports.keep(attempt, place);
            });
            // The next plan carries the refusal, so the maintainer gets the comment that says why.
            if (refused.get()) return place(attempt, command);
            if (!begun) return new Ended(new ActionResult.Abandoned());
            fenced = true;
            var created = issues.create(publicRepository, plan.title(), plan.body(), type);
            return record(attempt, command, plan, place.at(created), true);
        } catch (ProductFeedbackIssues.Held held) {
            // Each write here is the attempt's only one, so a held call proves that this attempt wrote nothing.
            return new Ended(new ActionResult.NotWritten(FileIssueAdapter.HELD_WAIT));
        } catch (ProductFeedbackIssues.Limited limited) {
            // The executor waits until the limit ends. Before a write that spends no attempt.
            if (!fenced) throw limited;
            return new Ended(new ActionResult.NotWritten(ActionExecutor.waitAfter(limited, attempt.attempt())));
        } catch (ProductFeedbackIssues.Refused refused) {
            failed(command.report(), refused);
            // A refused read says nothing about what an earlier attempt wrote.
            return new Ended(
                    attempt.writeStarted() && !fenced
                            ? new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()))
                            : new ActionResult.Failed(ActionStopReason.REJECTED));
        } catch (RuntimeException unclear) {
            failed(command.report(), unclear);
            // GitHub may hold what this attempt wrote: the next one looks at the kept place and does not create.
            return new Ended(
                    fenced || attempt.writeStarted()
                            ? new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()))
                            : new ActionResult.Retry(ActionExecutor.backoff(attempt.attempt())));
        }
    }

    private void failed(UUID feedbackId, RuntimeException failure) {
        meters.failed(failure);
        meters.promotion("failed");
        log.warn(
                "Product feedback promotion failed: feedbackId={}, error={}",
                feedbackId,
                failure.getClass().getSimpleName());
    }

    /**
     * The filing takes the publication as soon as its place is known, in the transaction that keeps the place. A filing
     * that changed meanwhile, or is erased, keeps what it has, and its private issue is left alone.
     *
     * @param created this attempt created the issue, so it knows what the issue shows
     */
    private Step record(ActionAttempt attempt, Command command, Plan plan, IssuePlace published, boolean created) {
        Step next = Objects.requireNonNull(transactions.execute(status -> {
            var done = new Ended(new ActionResult.Done(reports.stored(published)));
            var filing = filings.lock(command.report())
                    .filter(row -> isStill(row, plan.issue()))
                    .orElse(null);
            if (filing == null) return done;
            if (!reports.keep(attempt, published)) return new Ended(new ActionResult.Abandoned());
            ProductFeedback report = feedback.findById(command.report()).orElseThrow();
            Instant now = clock.instant();
            // A recovered issue can predate this render. Never label the private copy as the new public issue.
            filing.setIssueTitle(created ? plan.title() : null);
            filing.setIssueText(created ? plan.shown() : null);
            filing.setLastCommentId(null);
            filing.setUpdatedAt(now);
            if (!published.publicIssue()) {
                takeMadePrivate(filing, report, command, published);
                return done;
            }
            filing.setRoute(FilingRoute.PUBLIC);
            filing.setReason(FilingReason.NONE);
            filing.moveTo(published);
            filing.setIssueOpen(true);
            filing.setIssueStateReason(null);
            filing.setFollowedAt(now);
            notify(
                    filing,
                    report,
                    ProductFeedbackUpdatedEvent.Kind.PUBLISHED,
                    Objects.requireNonNull(published.url()),
                    now);
            return new FollowUp(plan.issue(), published, created);
        }));
        if (next instanceof FollowUp) meters.promotion("published");
        return next;
    }

    /**
     * Records a publication that the reporter made private, which a restore lost, as {@link FilingService#madePrivate}
     * did: the filing takes that issue and the reporter's withdrawal of public. The command goes on with that issue,
     * because the restore can also have lost a publication of it. The follow-up reads the issue from its start.
     */
    private void takeMadePrivate(
            ProductFeedbackFiling filing, ProductFeedback report, Command command, IssuePlace moved) {
        filing.keepPrivateAt(moved);
        if (!publish(filing, report, Objects.requireNonNull(moved.node()), command.requestedAt()))
            filing.endPublishRequest();
    }

    /**
     * Comments on the private issue and closes it. The report is already public, so a refusal of either ends the
     * command as done: the private issue then stays as it is, which {@code follow_up_refused} counts.
     */
    private ActionResult finish(ActionAttempt attempt, Command command, FollowUp followUp) {
        boolean fenced = followUp.fenced();
        var issue = followUp.privateIssue();
        try {
            if (!fenced && !attempt.fence().beginWrite()) return new ActionResult.Abandoned();
            fenced = true;
            boolean commented = accepted(command.report(), () -> comment(command, issue, followUp.text()));
            boolean closed = accepted(
                    command.report(),
                    () -> updates.close(issue.home(), Objects.requireNonNull(issue.number()), "completed"));
            if (!commented || !closed) meters.promotion("follow_up_refused");
            return new ActionResult.Done(reports.stored(followUp.published()));
        } catch (ProductFeedbackIssues.Held held) {
            // An earlier call of this attempt can have written, so this is no proof that nothing was written.
            return new ActionResult.Defer(FileIssueAdapter.HELD_WAIT);
        } catch (ProductFeedbackIssues.Limited limited) {
            // The executor waits until the limit ends.
            throw limited;
        } catch (RuntimeException unclear) {
            meters.failed(unclear);
            log.warn(
                    "Product feedback publication not finished: feedbackId={}, error={}",
                    command.report(),
                    unclear.getClass().getSimpleName());
            return fenced || attempt.writeStarted()
                    ? new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()))
                    : new ActionResult.Retry(ActionExecutor.backoff(attempt.attempt()));
        }
    }

    private static boolean accepted(UUID feedbackId, Runnable write) {
        try {
            write.run();
            return true;
        } catch (ProductFeedbackIssues.Refused refused) {
            log.warn("GitHub refused to change the private issue of a published report: feedbackId={}", feedbackId);
            return false;
        }
    }

    private boolean isStill(ProductFeedbackFiling filing, IssuePlace issue) {
        return filing.getState() == FilingState.HANDED_OVER
                && !filing.publicRoute()
                && reports.current(filing.getFeedbackId())
                        .filter(issue::sameIssue)
                        .isPresent();
    }

    /**
     * Reads back a {@code /publish} that a restore left live, as {@link #findPromotion} does. A found public issue is
     * only located, since the comment and the close on the private issue may not have run. The action keeps its
     * repository, so the attempt after the lift finds the issue and writes only those two. A published issue that the
     * reporter made private again is located too: it is never the filing's own issue, which carries another marker, so
     * the attempt after the lift finds it there and the command goes on with it. A report that is already public needs
     * only the comment and the close, so it is located without a read.
     *
     * <p>With a kept place, an attempt before the restore may have created the issue. Then a read that finds nothing does
     * not prove that no public issue exists.
     */
    CheckResult checkPublish(ActionCheck check, FileIssueAdapter.Publish publish) {
        var command = command(check.idempotencyKey(), check.readbackRef(), publish);
        var filing = transactions.execute(
                status -> filings.findById(command.report()).orElse(null));
        // The attempt after the lift finds no report, or no filed issue to publish from, and writes nothing.
        if (filing == null || filing.getState() != FilingState.HANDED_OVER) return new CheckResult.Absent();
        if (filing.publicRoute() && filing.getPublishRequestedBy() != null) return new CheckResult.Located();
        var frozen = command.recipient();
        String current = destinations.current().getPublicRepository();
        var recipient = frozen != null ? frozen : currentRecipient(current);
        // An unreachable public destination may hold the issue.
        if (recipient == null && current != null) return new CheckResult.Unknown();
        Instant since = command.since(filing);
        var earlier = findPromotion(command, recipient, since);
        if (earlier == null)
            return check.mayHaveWritten() && frozen != null
                    ? new CheckResult.Unprovable(ActionStopReason.WRITE_UNCONFIRMED.name())
                    : new CheckResult.Absent();
        if (frozen != null || !earlier.publicIssue()) return new CheckResult.Located();
        // Without the number: the filing takes the issue only after the lift, and the report's issue changes then.
        return new CheckResult.WithFollowUp(
                new CheckResult.Located(),
                new FileIssueAdapter.FoundPlace(IssuePlace.in(Objects.requireNonNull(recipient), since)));
    }

    /** The private destination may hold a publication that the reporter made private, so its absence is not proved. */
    private static final class PrivateDestinationUnreachable extends RuntimeException {
        private static final long serialVersionUID = 1L;

        PrivateDestinationUnreachable() {
            super("The private destination is unreachable");
        }
    }

    /**
     * Finds an earlier publication by its promotion marker: in the recipient, else in the private destination, since the
     * reporter's move to private keeps the marker. In the recipient, an attempt before 1.0 can have created the issue
     * under the report's earlier marker ({@link IssueRenderer#earlierPromotionMarker}).
     */
    private @Nullable IssuePlace findPromotion(
            Command command, ProductFeedbackIssues.@Nullable Repository recipient, Instant since) {
        String marker = command.marker().toString();
        if (recipient != null) {
            var published = issues.findByMarker(recipient, marker, since)
                    .or(() -> issues.findByMarker(
                            recipient,
                            IssueRenderer.earlierPromotionMarker(command.report())
                                    .toString(),
                            since));
            if (published.isPresent()) return IssuePlace.in(recipient, since).at(published.get());
        }
        var destination = destinations.current();
        if (destination.getPrivateRepository() == null) return null;
        var privateRepository =
                destination.reachPrivateRepository(issues).orElseThrow(PrivateDestinationUnreachable::new);
        return issues.findByMarker(privateRepository, marker, since)
                .map(IssuePlace.in(privateRepository, since)::at)
                .orElse(null);
    }

    /**
     * The earliest time a publication of the report can have changed its issue. It follows the private filing, so the
     * search starts at the filing's first attempt: a restore can lose an earlier command and its date.
     */
    private static Instant promotionSince(ProductFeedbackFiling filing, Instant requestedAt) {
        Instant first = filing.getFirstAttemptAt();
        Instant command = requestedAt.minusSeconds(60);
        return first != null && first.isBefore(command) ? first : command;
    }

    /**
     * Comments on the private issue once. The comment carries the command's marker, so an attempt after one whose write
     * may have reached GitHub looks for it before it comments again. A later command for the same issue has another
     * time, so it gets its own answer.
     */
    private void comment(Command command, IssuePlace issue, String text) {
        // The marker is on GitHub, so its text never changes.
        String marker = "<!-- hephaestus-publish:publish_report:" + command.report() + ":"
                + command.requestedAt().toEpochMilli() + " -->";
        if (updates.states(List.of(Objects.requireNonNull(issue.node()))).stream()
                .flatMap(state -> state.comments().stream())
                .anyMatch(comment -> comment.byApp() && comment.body().contains(marker))) return;
        updates.comment(issue.home(), Objects.requireNonNull(issue.number()), text + "\n\n" + marker);
    }

    /**
     * Ends the command in the transaction that ends its action, so a later {@code /publish} can ask again. The action
     * keeps its place: an earlier attempt may have created the issue, so a later command looks for it there first, and
     * an erasure finds it.
     */
    void publishEnded(UUID feedbackId) {
        filings.lock(feedbackId).ifPresent(ProductFeedbackFiling::endPublishRequest);
    }

    private record Plan(
            String login,
            IssuePlace issue,
            ProductFeedbackIssues.@Nullable Repository publicRepository,
            @Nullable String refusal,
            String title,
            String body,
            String shown,
            @Nullable String type,
            Instant since) {}

    /** The public destination as GitHub answered before the plan; both are null when the action kept its recipient. */
    private record Resolved(@Nullable String name, ProductFeedbackIssues.@Nullable Repository repository) {}

    /** An admin changed the public destination between its read and the plan. */
    private static final class DestinationChanged extends RuntimeException {
        private static final long serialVersionUID = 1L;

        DestinationChanged() {
            super("The public destination changed");
        }
    }

    /** Reads the public destination with no lock held, so a slow GitHub does not block the filing. */
    private Resolved resolve(Command command) {
        if (command.recipient() != null) return new Resolved(null, null);
        String name = destinations.current().getPublicRepository();
        return new Resolved(name, currentRecipient(name));
    }

    /**
     * Decides what the command publishes where, with no GitHub call. Its lane keeps it to one attempt at a time. Null when
     * the report no longer has the private issue that the command was given on.
     */
    private @Nullable Plan plan(Command command, Resolved resolved) {
        ProductFeedbackFiling filing = filings.lock(command.report()).orElse(null);
        String login = filing == null ? null : filing.getPublishRequestedBy();
        if (filing == null || login == null || filing.getState() != FilingState.HANDED_OVER || filing.publicRoute())
            return null;
        var issue = reports.current(command.report()).orElse(null);
        if (issue == null
                || issue.node() == null
                || !IssueRenderer.promotionMarker(command.report(), issue.node())
                        .equals(command.marker())) return null;
        Instant since = command.since(filing);
        Draft draft = filing.getDraftedAt() == null ? null : routing.read(filing.getDraft());
        FilingReason refused = RoutingGate.refusePromotion(
                routing.consentCurrent(filing, destinations.current()), draft, filing.isRiskLatch());
        var frozen = command.recipient();
        String current = destinations.current().getPublicRepository();
        if (frozen == null && !Objects.equals(current, resolved.name())) throw new DestinationChanged();
        var publicRepository = frozen != null ? frozen : resolved.repository();
        // A kept recipient is always reconciled; after an absent result, one that is no longer the destination is
        // refused, never written to.
        if (refused == null
                && (publicRepository == null
                        || current == null
                        || !publicRepository.fullName().equalsIgnoreCase(current))) {
            refused = FilingReason.DESTINATION_UNAVAILABLE;
        }
        if (refused != null || draft == null || publicRepository == null)
            return new Plan(login, issue, publicRepository, refusalText(refused), "", "", "", null, since);
        ProductFeedback report = feedback.findById(filing.getFeedbackId()).orElseThrow();
        var rendered = IssueRenderer.render(
                draft,
                new IssueRenderer.Context(
                        report.getAppVersion(), filing.getPageRoute(), null, filing.getDraftedAt() != null),
                publicRepository.fullName(),
                null,
                null,
                null,
                command.marker().toString(),
                routing.version());
        return new Plan(
                login,
                issue,
                publicRepository,
                null,
                rendered.title(),
                rendered.body(),
                rendered.shown(),
                draft.type() == Draft.Type.BUG ? "Bug" : "Feature",
                since);
    }

    private ProductFeedbackIssues.@Nullable Repository currentRecipient(@Nullable String name) {
        return name == null ? null : issues.repository(name).orElse(null);
    }

    private static final String PRIVATE_UNREACHABLE =
            "This report cannot be published now: the private repository is unreachable. Comment /publish again later.";

    private static String refusalText(@Nullable FilingReason reason) {
        return switch (reason == null ? FilingReason.NO_DRAFT : reason) {
            case OPTED_OUT -> "The reporter did not allow public, so this report stays private.";
            case SECURITY -> "Security reports stay private.";
            case REDACTION, ABOUT_PERSON -> "Personal data was found in this report, so it stays private.";
            case ABUSE -> "This report was marked as abuse, so it stays private.";
            case NO_DRAFT ->
                "This report has no model draft to publish. File a new issue by hand if it should be public.";
            default -> "This report cannot be published now: no public repository is reachable.";
        };
    }
}
