package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import java.util.Set;
import org.springframework.context.ApplicationContext;
import tools.jackson.databind.ObjectMapper;

/** What may read the results of the running test, on a server that has fewer sources of work than this one. */
public final class ResultSourcesFixture {
    private ResultSourcesFixture() {}

    /** Until the running test ends, no source access owns work of these {@code kinds}. */
    public static void withoutSourcesOf(ApplicationContext beans, Set<ItemKind> kinds) {
        var others = beans.getBeansOfType(ItemSourceAccess.class).values().stream()
                .filter(access -> access.kinds().stream().noneMatch(kinds::contains))
                .toList();
        OwnDoubles.useWith(
                beans,
                beans.getBean(ResultSourceAuthorization.class),
                new ResultWorkRefusals(
                        others,
                        beans.getBean(SourceSuppressions.class),
                        beans.getBean(ReviewPracticeQueries.class),
                        beans.getBean(ObjectMapper.class)));
    }
}
