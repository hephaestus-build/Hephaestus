package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingNews.About;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingsAdmitted;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingsDecided;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Tells who listens what became of Findings, in the transaction that stored it. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FindingAnnouncements {
    private final FindingNewsRepository news;
    private final ApplicationEventPublisher events;

    /**
     * What this run stored at {@code at}. The caller leaves out a trial.
     *
     * @param unnamed whom a Finding is told to when its question holds nobody responsible
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void admitted(CriterionChecks.By by, List<About> unnamed, Instant at) {
        events.publishEvent(new FindingsAdmitted(
                by.workspace(), by.item(), by.review(), by.run(), by.version(), news.of(by, unnamed, at)));
    }

    /** What an admin decided at {@code at} about Findings of the item. Nothing is told when only an answer changed. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void decided(long workspace, long item, UUID dispute, Instant at) {
        var findings = news.decided(workspace, item, at);
        if (!findings.isEmpty()) events.publishEvent(new FindingsDecided(workspace, item, dispute, findings));
    }
}
