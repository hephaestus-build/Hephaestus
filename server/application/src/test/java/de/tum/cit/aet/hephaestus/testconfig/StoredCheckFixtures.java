package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.reviews.checks.StoredChecks;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.testconfig.SlackThreadTestSupport.ThreadCheck;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * One practice of a workspace and the checks that a review stored for it. A tool must not know Reviews, and the tests
 * of a tool still prove which checks an erasure in the tool removes.
 */
public final class StoredCheckFixtures {
    private final ApplicationContext beans;
    private final JdbcTemplate rows;
    private final long workspaceId;
    private final PublishedCriteria.PracticePin practice;

    public StoredCheckFixtures(ApplicationContext beans, JdbcTemplate rows, Workspace workspace, String slugPrefix) {
        this(
                beans,
                rows,
                workspace.getId(),
                SlackThreadTestSupport.newPractice(beans.getBean(PublishedCriteria.class), workspace, slugPrefix));
    }

    public StoredCheckFixtures(
            ApplicationContext beans, JdbcTemplate rows, long workspaceId, PublishedCriteria.PracticePin practice) {
        this.beans = beans;
        this.rows = rows;
        this.workspaceId = workspaceId;
        this.practice = practice;
    }

    public ThreadCheck onThread(ItemRef item, long developerId) {
        return SlackThreadTestSupport.seedThreadCheck(
                beans.getBean(ReviewRepository.class),
                beans.getBean(ReviewPracticeRepository.class),
                beans.getBean(ReviewItemRepository.class),
                rows,
                item,
                beans.getBean(StoredChecks.class),
                workspaceId,
                practice,
                developerId);
    }

    public ThreadCheck onThread(long threadId, long developerId) {
        return SlackThreadTestSupport.seedThreadCheck(
                beans.getBean(ReviewRepository.class),
                beans.getBean(ReviewPracticeRepository.class),
                beans.getBean(ReviewItemRepository.class),
                rows,
                beans.getBean(StoredChecks.class),
                workspaceId,
                practice,
                threadId,
                developerId);
    }

    public UUID on(ItemRef item, long developerId) {
        return SlackThreadTestSupport.seedCheck(
                        beans.getBean(ReviewRepository.class),
                        beans.getBean(ReviewPracticeRepository.class),
                        beans.getBean(ReviewItemRepository.class),
                        item,
                        beans.getBean(StoredChecks.class),
                        workspaceId,
                        practice,
                        developerId)
                .getId();
    }

    public boolean has(UUID check) {
        return beans.getBean(CheckRepository.class).findById(check).isPresent();
    }
}
