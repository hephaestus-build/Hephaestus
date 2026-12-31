package de.tum.cit.aet.hephaestus.mentoring.feedback.delivery;

import de.tum.cit.aet.hephaestus.mentoring.spi.PracticePageCards;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import java.util.Collection;
import java.util.Objects;
import org.springframework.stereotype.Component;

@Component
public class PracticePageFeedbackRouter {
    public boolean supportsPattern(Result about, Collection<Result> support) {
        return about.getAboutAccountId() != null
                && about.getOutcome() == ResultOutcome.NOT_MET
                && PracticePageCards.supportsPattern(support.stream()
                        .filter(row -> row.getWorkspaceId() == about.getWorkspaceId()
                                && row.getPracticeId() == about.getPracticeId()
                                && Objects.equals(row.getAboutAccountId(), about.getAboutAccountId())
                                && row.getOutcome() == ResultOutcome.NOT_MET)
                        .map(Result::getItemId)
                        .distinct()
                        .count());
    }
}
