package de.tum.cit.aet.hephaestus.reviews.adapter;

import static java.util.Comparator.naturalOrder;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.adapter.PracticesPrivacyRepository.ErasedOfItem;
import de.tum.cit.aet.hephaestus.reviews.adapter.PracticesPrivacyRepository.LockedReview;
import de.tum.cit.aet.hephaestus.reviews.contract.ChecksErased;
import de.tum.cit.aet.hephaestus.reviews.check.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.review.CalibrationCleanup;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckErasureCause;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * The one way that an integration's erasure removes the practice checks derived from its work, and their feedback:
 * the same rows whether a disconnect, an uninstall or a person's erasure asks (ADR 0024). An erasure names the work,
 * and only this class selects its rows, after it stopped every review of the work that is still queued or running.
 * Unless the checks reach their retention, the Hephaestus answers that showed the feedback in a conversation lose
 * their text in the same transaction, with what derives from them.
 *
 * <p>It locks the reviews, then the checks in id order, then reads and locks their feedback, then the copies, as
 * the feedback writer takes them. The writer holds each check it cites, so its feedback commits
 * before the read or waits until the checks are gone. The personal holds the feedback side ({@link FeedbackErasure}).
 * Unless the checks reach their retention, the caller of an erasure already holds the workspace's context fence: a
 * caller that takes it too late is refused here.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class DerivedCheckEraser {
    private final PracticesPrivacyRepository rows;
    private final Optional<CalibrationCleanup> calibration;
    private final ReviewTermination termination;
    private final EndedVersionRepository reviews;
    private final FeedbackErasure erasure;
    private final CheckRepository checks;
    private final ConversationContextLocks context;
    private final ItemIndexService items;
    private final ApplicationEventPublisher events;

    /**
     * Erases everything that Hephaestus derived from {@code work}, in the caller's transaction, and returns the rows
     * erased. The review locks come before the selection of the checks. A check that was stored first is thus
     * selected, and an attempt that comes later finds its review cancelled and stores nothing. A new review of the work
     * shares the context fence that the caller holds, so none starts before the caller commits.
     */
    int erase(long ws, ErasedWork work) {
        context.requireExcluded(ws);
        var itemIds = itemIds(ws, work);
        var stopped = stop(ws, work, itemIds);
        int erased = erase(ws, checkIds(ws, work, itemIds), CheckErasureCause.WITHDRAWAL);
        // After the checks about the person are gone, a check about somebody else can still quote the person.
        Long person = work.person();
        if (person != null) erased += rows.endQuotesBy(ws, work.kinds(), work.everySource(), itemIds, person);
        // The checks of the erased items are gone. A check of other work can still quote one of these items.
        else if (itemIds.length > 0) {
            // A session names what it read of that check by the work of the check, not by the quoted item.
            tell(ws, rows.quoting(ws, itemIds));
            erased += rows.endQuotesOf(ws, itemIds);
        }
        return erased + clearTrialReports(ws, stopped);
    }

    /** The age of the source says nothing about when its review started. Keep the answers on their own retention. */
    void expire(long ws, ErasedWork work) {
        var itemIds = itemIds(ws, work);
        var stopped = stop(ws, work, itemIds);
        erase(ws, checkIds(ws, work, itemIds), CheckErasureCause.RETENTION);
        if (work.person() == null && itemIds.length > 0) rows.endQuotesOf(ws, itemIds);
        clearTrialReports(ws, stopped);
    }

    /**
     * Deletes the saved cases of {@code work}. What a run stored of it goes with its artifacts, when the source says
     * that its words are erased.
     */
    void forgetCapturedWork(long ws, ErasedWork work) {
        var ids = itemIds(ws, work);
        if (!work.personal()) rows.lockSavedTrials(ws, work.kinds(), work.everySource(), ids);
        eraseCases(ws, work, ids);
    }

    private void eraseCases(long ws, ErasedWork work, Long[] ids) {
        // A person's erasure uses the copy identities, not every item of that provider.
        if (work.personal()) return;
        String kinds = work.kinds();
        calibration.ifPresent(c -> c.workspace(ws, false));
        rows.eraseCases(
                ws,
                kinds.equals("%") ? null : kinds.endsWith("%") ? kinds.substring(0, kinds.length() - 1) : kinds,
                work.everySource() ? null : ids);
    }

    /** The report of a trial can quote the work before the trial stores its first check. */
    private int clearTrialReports(long ws, List<LockedReview> locked) {
        if (locked.isEmpty()) return 0;
        return reviews.clearTrialReports(
                ws, locked.stream().map(LockedReview::getId).toArray(UUID[]::new));
    }

    /**
     * Stops every review of {@code work} that is still queued or running, in the caller's transaction, and returns all
     * reviews of the work, locked. It also deletes saved cases of the work. An attempt that comes later finds its review cancelled and stores
     * nothing. A caller without the context fence holds the workspace row, which a new review also locks first.
     */
    List<LockedReview> stop(long ws, ErasedWork work) {
        return stop(ws, work, itemIds(ws, work));
    }

    private List<LockedReview> stop(long ws, ErasedWork work, Long[] itemIds) {
        var locked =
                rows.lockReviews(ws, work.kinds(), work.everySource(), itemIds, work.person(), work.copiedPerson());
        for (var review : locked)
            if (!ReviewStatus.valueOf(review.getStatus()).isTerminal()) termination.cancel(ws, review.getId());
        eraseCases(ws, work, itemIds);
        return locked;
    }

    private Long[] itemIds(long ws, ErasedWork work) {
        var sources = work.sources();
        var origin = work.origin();
        if (origin != null) {
            if (ws != origin.workspaceId()) throw new IllegalArgumentException("Source belongs to another workspace");
            return (sources == null ? items.imports(origin) : items.documentImports(origin, sources))
                    .toArray(Long[]::new);
        }
        if (sources == null || sources.isEmpty()) return new Long[0];
        return items.idsOfSources(
                        ws,
                        sources.stream()
                                .map(id -> new ItemIndexService.Source(work.kinds(), id))
                                .toList())
                .keySet()
                .toArray(Long[]::new);
    }

    private List<UUID> checkIds(long ws, ErasedWork work, Long[] itemIds) {
        if (work.personal() && work.person() == null) return List.of();
        return rows.checkIds(ws, work.kinds(), work.everySource(), itemIds, work.person());
    }

    /**
     * Erases {@code ids} and the feedback based on them, each with its whole quiet-edit lineage, in the caller's
     * transaction; returns the rows erased. The cause tells the personal whether the answers that showed the feedback
     * go too.
     */
    int erase(long ws, List<UUID> ids, CheckErasureCause cause) {
        if (cause != CheckErasureCause.RETENTION) context.requireExcluded(ws);
        if (ids.isEmpty()) return 0;
        var selected = ids.toArray(UUID[]::new);
        checks.lockInIdOrder(ws, selected);
        // A session can still repeat what it read. Words of a check that reached its retention end at their own age.
        var worked = rows.itemsOf(ws, selected);
        if (cause != CheckErasureCause.RETENTION) tell(ws, worked);
        // An admission that gives one of them a new finding ends first. It takes the feedback plan after that.
        var problems = rows.lockSightedProblems(ws, selected);
        var sighted = new FeedbackErasure.Sighted(
                worked.stream().map(ErasedOfItem::getItemId).toList(), problems);
        int erased = erasure.eraseBasedOn(ws, ids, sighted, cause);
        // Before the checks, which tell what the review judged.
        rows.deleteJudgedItems(ws, selected);
        checks.keepReplaced(ws, selected);
        erased += rows.deleteChecks(ws, selected);
        return erased + rows.deleteProblemsWithoutFinding(ws, problems.toArray(UUID[]::new));
    }

    private void tell(long ws, List<ErasedOfItem> items) {
        if (items.isEmpty()) return;
        events.publishEvent(new ChecksErased(
                UUID.randomUUID(),
                ws,
                items.stream().map(ErasedOfItem::getItemId).collect(Collectors.toSet()),
                items.stream().map(ErasedOfItem::getSince).min(naturalOrder()).orElseThrow()));
    }
}
