package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.practices.PracticeDrafts;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeFilters;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

/** The JPA slices load the Reviews repository fragments without component scanning. */
@TestConfiguration(proxyBeanMethods = false)
@Import({ReviewPracticeFilters.class, ReviewPracticeQueriesAdapter.class, PracticeDrafts.class})
public class ReviewPracticeFilterConfiguration {}
