package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The comments that asked for a review and started none, as news of their item. This keeps the fact and wakes the work
 * session. The session decides whether the comment gets an answer ({@link OnWork#answer}).
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class RefusedRequests {
    /** The time and the reason follow. The news has no other place for a time. */
    private static final String REFUSED = "a person asked for a review in a comment, and none started at ";

    private static final String REASON = ": ";
    private static final String UNANSWERED = "unanswered:";

    private final PlanLock locks;
    private final ItemNumberRepository numbers;
    private final ItemNewsRepository newsRows;
    private final SessionItemReadRepository reads;
    private final Clock clock;

    /** @param at when the server refused to start a review */
    public record Refusal(String id, String thread, Instant at, String why) {
        private static Refusal of(News news) {
            String text = news.what().substring(REFUSED.length());
            int end = text.indexOf(REASON);
            return new Refusal(
                    news.id(),
                    news.touches().getFirst().substring(Touch.THREAD.length()),
                    Instant.parse(text.substring(0, end)),
                    text.substring(end + REASON.length()));
        }
    }

    /** @param why the reason in words that everybody who can read the work may read */
    @Transactional
    public void refused(long workspaceId, long itemId, String id, String thread, String why) {
        locks.lock(workspaceId, itemId)
                .tellWork(id, REFUSED + clock.instant() + REASON + why, List.of(Touch.thread(thread)));
    }

    /** No text answers the comment that asked. The plan keeps why. */
    @Transactional
    public void leave(long workspaceId, long itemId, Refusal refusal, String why) {
        locks.lock(workspaceId, itemId)
                .arrive(
                        UNANSWERED + refusal.id(),
                        "the comment gets no answer: " + why,
                        List.of(Touch.thread(refusal.thread())),
                        Stops.NEVER,
                        null);
    }

    /** Whether the plan keeps that this request gets no answer. */
    @Transactional(readOnly = true)
    public boolean left(long workspaceId, long itemId, String id) {
        locks.bind(workspaceId);
        return newsRows.numberOf(workspaceId, itemId, UNANSWERED + id).isPresent();
    }

    /** The refused requests of the item, without those that get no answer. */
    @Transactional(readOnly = true)
    public List<Refusal> open(long workspaceId, long itemId) {
        locks.bind(workspaceId);
        List<News> news = newsRows.after(workspaceId, itemId, 0).stream()
                .map(ItemNews::news)
                .toList();
        Set<String> ids = news.stream().map(News::id).collect(Collectors.toSet());
        return news.stream()
                .filter(one -> one.what().startsWith(REFUSED) && !ids.contains(UNANSWERED + one.id()))
                .map(Refusal::of)
                .toList();
    }

    /**
     * The number up to which the shared session has read everything once it decided about the refused requests. Empty
     * when other news waits for it, or the item has no news at all.
     */
    @Transactional(readOnly = true)
    public Optional<Long> readWith(long workspaceId, long itemId) {
        locks.bind(workspaceId);
        // Read first: news that arrives meanwhile has a higher number, so it stays unread.
        Optional<Long> head = numbers.read(workspaceId, itemId).map(ItemNumberRepository.Head::n);
        String session = Sessions.shared(itemId);
        List<News> unread = reads.unreadOfItem(workspaceId, session, itemId).stream()
                .flatMap(followed -> locks.unread(workspaceId, itemId, session, followed.read()).stream())
                .toList();
        if (!unread.stream()
                .allMatch(one -> one.what().startsWith(REFUSED) || one.id().startsWith(UNANSWERED)))
            return Optional.empty();
        return unread.isEmpty() ? head : Optional.of(unread.getLast().n());
    }
}
