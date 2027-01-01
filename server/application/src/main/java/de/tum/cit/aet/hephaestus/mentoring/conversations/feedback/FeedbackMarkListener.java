package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckMarkChanged;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckMarkKind;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
@ConditionalOnServerRole
public class FeedbackMarkListener {
    private final ItemPlans plans;
    private final CheckFactsQuery checks;

    @EventListener
    public void marked(CheckMarkChanged mark) {
        if (mark.kind() != CheckMarkKind.INCORRECT) return;
        long ws = mark.workspaceId();
        var findings = checks.findingsOf(ws, mark.checkId());
        if (findings.isEmpty()) return;
        var check = checks.facts(ws, List.of(mark.checkId())).getFirst();
        plans.reconsider(ws, check.itemId(), mark.markId(), mark.removed(), findings);
    }
}
