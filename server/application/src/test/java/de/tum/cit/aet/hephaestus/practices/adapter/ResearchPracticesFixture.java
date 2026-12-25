package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.practices.PracticeReviewDigest;
import de.tum.cit.aet.hephaestus.practices.contract.ResearchPractices;
import de.tum.cit.aet.hephaestus.practices.curated.BundledPracticeCatalogLoader;
import org.springframework.context.ApplicationContext;

/** What Practices tells the research dataset, with every practice that the release ships. */
public final class ResearchPracticesFixture {

    private ResearchPracticesFixture() {}

    /** @param shipped the loader of the release, not the small catalog of the shared application */
    public static ResearchPractices with(BundledPracticeCatalogLoader shipped, ApplicationContext context) {
        return new ResearchPracticesAdapter(
                context.getBean(ResearchPracticeRepository.class),
                new BundledStandards(shipped, context.getBean(PracticeReviewDigest.class)));
    }
}
