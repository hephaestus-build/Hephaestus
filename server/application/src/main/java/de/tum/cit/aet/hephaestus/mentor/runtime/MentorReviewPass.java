package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the mentor's review work on its own thread while {@link MentorReviewProperties#enabled()} is set: for each
 * account with review work, the intake of its sealed reviews, then the control pass over its review requests. Both
 * are database only and skip a row that another replica holds, so every replica can run them at once. A step that fails
 * for an account is passed over until the next run, and the other step still runs.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("It iterates accounts, not workspaces: each account's work runs bound to that account alone")
public class MentorReviewPass {
    private static final Logger log = LoggerFactory.getLogger(MentorReviewPass.class);

    static final int OWNERS_PER_PAGE = 100;
    static final int EVENTS_PER_ACCOUNT = 20;

    private final MentorReviewProperties properties;
    private final MentorReviewIntakePass intake;
    private final MentorAttempts attempts;

    @Scheduled(fixedDelay = 15, initialDelay = 30, timeUnit = TimeUnit.SECONDS)
    public void run() {
        if (!properties.enabled()) return;
        long after = Long.MIN_VALUE;
        List<Long> page;
        do {
            page = intake.owners(after, OWNERS_PER_PAGE);
            for (long account : page) {
                try {
                    var _ = intake.admit(account, EVENTS_PER_ACCOUNT);
                } catch (RuntimeException failed) {
                    log.warn("The mentor's review intake failed for one account; the next run tries it again", failed);
                }
                // A failed intake must not keep the account's overdue work from ending.
                try {
                    var _ = attempts.control(account, MentorRequest.Kind.REVIEW, EVENTS_PER_ACCOUNT);
                } catch (RuntimeException failed) {
                    log.warn(
                            "The mentor's review timeouts failed for one account; the next run tries it again", failed);
                }
            }
            if (!page.isEmpty()) after = page.getLast();
        } while (page.size() == OWNERS_PER_PAGE);
    }
}
