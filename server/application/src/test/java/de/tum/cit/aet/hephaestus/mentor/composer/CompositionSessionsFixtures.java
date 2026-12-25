package de.tum.cit.aet.hephaestus.mentor.composer;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.job.CompositionToolTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackRepair;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewProperties;
import java.time.Duration;
import org.springframework.context.ApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/** Sessions over the application's own beans that ask for a provider readback every 10 ms, not every second. */
public final class CompositionSessionsFixtures {
    private CompositionSessionsFixtures() {}

    public static CompositionSessions withShortReadbackPause(ApplicationContext context, CompositionPlans plans) {
        return new CompositionSessions(
                context.getBean(CompositionAdmissions.class),
                context.getBean(PracticeReviewProperties.class),
                context.getBean(JsonMapper.class),
                context.getBean(FeedbackRepair.class),
                context.getBean(CompositionToolTrace.class),
                plans,
                context.getBean(RunModelAdmission.class),
                Duration.ZERO);
    }
}
