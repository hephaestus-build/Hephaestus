package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionSource.Outcome;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredChange;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredDiscussion;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.metrics.ScmMetrics;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Slf4j
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmWorkLookup {
    private final StoredWorkReader stored;
    private final ScmItemAccess items;
    private final List<ScmDiscussionSource> discussions;
    private final MeterRegistry meters;

    /** A failed provider read leaves capture to report the gap from the mirror. */
    void readDiscussion(long workspaceId, long connectionId, IntegrationKind kind, ScmDiscussionSource.Target target) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A discussion is fetched only outside a database transaction");
        ScmDiscussionRead read;
        try {
            read = discussions.stream()
                    .filter(source -> source.kind().equals(kind))
                    .findFirst()
                    .map(source -> source.read(workspaceId, connectionId, target))
                    .orElse(ScmDiscussionRead.of(Outcome.NOT_ADMITTED));
        } catch (RuntimeException failure) {
            read = ScmDiscussionRead.failed(failure);
        }
        Outcome outcome = read.outcome();
        Counter.builder(ScmMetrics.DISCUSSION_READS)
                .description("Provider discussion reads before evidence capture")
                .tag("provider", kind.name().toLowerCase(Locale.ROOT))
                .tag("outcome", outcome.name().toLowerCase(Locale.ROOT))
                .register(meters)
                .increment();
        (outcome == Outcome.WHOLE ? log.atInfo() : log.atWarn())
                .log(
                        "Discussion read before capture: provider={}, outcome={}, workspaceId={}, issueId={}{}",
                        kind,
                        outcome,
                        workspaceId,
                        target.id(),
                        read.reason() == null ? "" : ", reason=" + read.reason());
    }

    /** The discussion of {@code work} when a new read can complete what is stored of it. */
    Optional<ScmDiscussionSource.Target> missingDiscussion(Work work) {
        return stored.discussion(work.work().id())
                .filter(StoredDiscussion::readNow)
                .map(_ -> ScmDiscussionSource.Target.of(work.work(), work.change() != null));
    }

    /** The stored reviews among {@code reviewIds}, by id. */
    Map<Long, StoredReview> reviews(Set<Long> reviewIds) {
        return stored.reviews(reviewIds).stream()
                .collect(Collectors.toMap(review -> Objects.requireNonNull(review.id()), Function.identity()));
    }

    /**
     * The work of an item as stored now.
     *
     * @param issue the work, when it is an issue
     * @param change the work, when it is a change
     * @param review the review of {@code change} that the item is
     */
    record Work(
            StoredWork work,
            @Nullable StoredIssue issue,
            @Nullable StoredChange change,
            @Nullable StoredReview review) {
        StoredChange requireChange() {
            return Objects.requireNonNull(change, "The work is no change");
        }
    }

    /**
     * The change of a review, or the issue or the change itself. It refuses as {@link ScmItemAccess#gone} work that is not
     * stored, and a review that is nobody's work any more because its reviewer was erased (#6209).
     */
    Work current(ItemRef item) {
        long sourceId = items.rowId(item);
        if (item.kind().isIssue()) {
            var issue = stored.issue(sourceId).orElseThrow(ScmItemAccess::gone);
            return new Work(issue.work(), issue, null, null);
        }
        StoredReview review = null;
        if (item.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW)) {
            review = stored.review(sourceId).orElseThrow(ScmItemAccess::gone);
            sourceId = review.changeId();
        } else if (!item.kind().isChange()) throw ScmItemAccess.gone();
        var change = stored.change(sourceId).orElseThrow(ScmItemAccess::gone);
        return new Work(change.work(), null, change, review);
    }

    /** The issues that the tool closes with the change. */
    List<StoredIssue> closedBy(ItemRef change) {
        return stored.closedBy(change);
    }
}
