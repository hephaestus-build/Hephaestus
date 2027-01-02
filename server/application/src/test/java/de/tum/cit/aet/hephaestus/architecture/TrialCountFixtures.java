package de.tum.cit.aet.hephaestus.architecture;

import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Figures about reviews in each form that {@link TrialCountsArchTest} has to see, and ones that it accepts. */
final class TrialCountFixtures {
    private TrialCountFixtures() {}

    interface Reviews extends Repository<Review, UUID> {
        @Query(value = "SELECT avg(r.id) FROM item i JOIN review r ON r.item_id = i.id", nativeQuery = true)
        double mean();

        @Query(
                value = "SELECT count(*) FROM review r JOIN item i ON i.id = r.item_id WHERE i.kind = :itemKind",
                nativeQuery = true)
        long byItemKind(String itemKind);

        // The second part compares the kind, which decides nothing for the first.
        @Query(
                value = "SELECT count(*) FROM review UNION ALL SELECT count(*) FROM review WHERE kind <> 'TRIAL'",
                nativeQuery = true)
        long besideADecidedOne();

        long countByWorkspaceId(long workspaceId);

        long countByWorkspaceIdAndKindNot(long workspaceId, ReviewKind kind);

        @Query("SELECT count(r) FROM Review r WHERE r.kind <> 'TRIAL'")
        long decided();

        @Query(value = "SELECT count(*) FROM review_check r WHERE " + BoardAudience.CHECK, nativeQuery = true)
        long guardedResults();

        @Query(value = "SELECT id FROM review", nativeQuery = true)
        UUID noFigure();
    }

    static final class Store {
        private final JdbcClient jdbc;

        Store(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }

        long total() {
            return jdbc.sql("SELECT count(*) FROM review WHERE status = 'COMPLETE'")
                    .query(Long.class)
                    .single();
        }
    }
}
