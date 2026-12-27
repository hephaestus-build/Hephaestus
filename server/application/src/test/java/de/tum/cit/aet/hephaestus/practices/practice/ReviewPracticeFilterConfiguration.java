package de.tum.cit.aet.hephaestus.practices.practice;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeMeanings;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeFilters;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/** The JPA slices load the Reviews repository fragments without component scanning. */
@TestConfiguration(proxyBeanMethods = false)
@Import(ReviewPracticeFilters.class)
public class ReviewPracticeFilterConfiguration {

    /** Only the queue filter of the review list asks it, and no slice reads that list. */
    @Bean
    AgentRuns agentRuns() {
        return mock(AgentRuns.class);
    }

    /** Only the filters of the review and result lists ask Practices, and no slice reads those lists. */
    @Bean
    PracticeVersions practiceVersions() {
        return mock(PracticeVersions.class);
    }

    @Bean
    PracticeMeanings practiceMeanings() {
        return mock(PracticeMeanings.class);
    }
}
