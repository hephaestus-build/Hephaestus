package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.accounts.account.people.People.AccountView;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.Conversations;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringPermission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Became;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Told;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Update;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.People;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Where;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingNews;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingNews.News;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingsAdmitted;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingsDecided;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewSnapshotQuery;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Puts what a review found into the feedback plan of the item, in the transaction that stores it.
 *
 * <p>Only the author of the item is told on the work, and only while the switches of Mentoring and the author allow
 * comments there. Everybody else whom a Finding is about is told in a private conversation. {@link FeedbackGate} asks
 * again at the send.
 *
 * <p>A review gives the author at most one thing that they did well, and only when it is said for the first time.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FindingPlans {
    private final ItemPlans plans;
    private final FindingWords words;
    private final ReviewSnapshotQuery reviews;
    private final WorkItems work;
    private final MentoringPermission permission;
    private final de.tum.cit.aet.hephaestus.accounts.account.people.People accounts;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void on(FindingsAdmitted event) {
        // The feedback of a board has a record of its own, so that it can wait for the person who asked.
        if (isBoard(event)) return;
        boolean tells = !ofEarlierWork(event);
        var updates = updates(event.workspaceId(), event.itemId(), event.findings(), tells);
        // A review that found nothing still says that it ended, except about earlier work, which tells nobody.
        if (tells || !updates.isEmpty()) {
            plans.reviewCompleted(
                    event.workspaceId(),
                    event.itemId(),
                    event.reviewId(),
                    "findings:" + event.runId(),
                    event.itemVersion(),
                    updates);
        }
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void on(FindingsDecided event) {
        plans.disputeDecided(
                event.workspaceId(),
                event.itemId(),
                event.disputeId(),
                updates(event.workspaceId(), event.itemId(), event.findings(), true));
    }

    private List<Update> updates(long workspaceId, long itemId, List<FindingNews> findings, boolean tells) {
        Map<UUID, FindingWords.Words> said = words.of(
                workspaceId, findings.stream().map(FindingNews::versionId).toList());
        boolean onWork =
                findings.stream().anyMatch(news -> !news.about().isEmpty()) && mayTalkOnWork(workspaceId, itemId);
        Map<Long, AccountView> people = accounts.findAll(findings.stream()
                .flatMap(news -> news.about().stream())
                .map(FindingNews.About::accountId)
                .collect(Collectors.toSet()));
        List<Update> updates = new ArrayList<>();
        boolean toldStrength = false;
        for (FindingNews news : findings) {
            var became = switch (news.news()) {
                case FIRST, AGAIN, RETURNED -> Became.SAID;
                case CHANGED -> Became.CHANGED;
                case REPAIRED -> Became.REPAIRED;
                case WITHDRAWN -> Became.WITHDRAWN;
                case LAPSED -> Became.LAPSED;
            };
            boolean gone = became != Became.SAID && became != Became.CHANGED;
            if (gone) {
                updates.add(Update.gone(news.findingId(), news.versionId(), became));
                continue;
            }
            var text = said.get(news.versionId());
            // While the erasure of a person runs, its words are not there to be told.
            if (text == null) continue;
            if (news.positive()) {
                List<Told> author =
                        tells && !toldStrength && news.news() == News.FIRST ? author(news, people, onWork) : List.of();
                toldStrength |= !author.isEmpty();
                updates.add(
                        Update.strength(news.findingId(), news.versionId(), author, text.statement(), places(text)));
                continue;
            }
            updates.add(Update.said(
                    news.findingId(),
                    news.versionId(),
                    became,
                    Objects.requireNonNull(news.severity()),
                    tells ? told(news.about(), people, onWork) : List.of(),
                    text.statement(),
                    places(text)));
        }
        return updates;
    }

    private static List<Told> author(FindingNews news, Map<Long, AccountView> people, boolean mayTalkOnWork) {
        return told(
                news.about().stream().filter(FindingNews.About::authorOfItem).toList(), people, mayTalkOnWork);
    }

    private static List<Told> told(
            List<FindingNews.About> people, Map<Long, AccountView> accounts, boolean mayTalkOnWork) {
        List<Told> told = new ArrayList<>();
        for (var about : people) {
            var account = accounts.get(about.accountId());
            if (account == null || account.erased()) continue;
            boolean onWork = mayTalkOnWork && about.authorOfItem() && account.feedbackDeliveryEnabled();
            // Somebody who never signed in, or may not, has no personal session, so only the work can reach them.
            String person = account.active() ? People.person(account.id()) : People.toolAccount(account.id());
            if (onWork || account.active()) told.add(new Told(person, onWork));
        }
        return told;
    }

    private boolean mayTalkOnWork(long workspaceId, long itemId) {
        return work.items(workspaceId, Set.of(itemId)).stream()
                .anyMatch(item -> permission
                        .off(workspaceId, item.connectionId(), Conversations.SHARED)
                        .isEmpty());
    }

    private boolean isBoard(FindingsAdmitted event) {
        return ItemKind.CAPTURED_BOARD.equals(
                work.kinds(event.workspaceId(), Set.of(event.itemId())).get(event.itemId()));
    }

    private boolean ofEarlierWork(FindingsAdmitted event) {
        return reviews.kindAndOrigin(event.workspaceId(), event.reviewId())
                .filter(review -> review.origin() != ReviewOrigin.BACKFILL)
                .isEmpty();
    }

    /** In a description or a comment the lines count inside that text, so only a file gives a place. */
    private static List<Where> places(FindingWords.Words text) {
        return text.places().stream()
                .filter(place -> !place.removed()
                        && place.partKey() != null
                        && (PartType.CHANGED_FILE.wire().equals(place.partType())
                                || PartType.FILE.wire().equals(place.partType())))
                .map(place -> new Where(Objects.requireNonNull(place.partKey()), place.from(), place.to()))
                .distinct()
                .toList();
    }
}
