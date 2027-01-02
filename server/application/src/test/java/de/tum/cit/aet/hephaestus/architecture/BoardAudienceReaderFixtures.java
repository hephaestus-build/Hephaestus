package de.tum.cit.aet.hephaestus.architecture;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import jakarta.persistence.criteria.CriteriaQuery;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * One read of each form that {@link BoardAudienceReadersArchTest} must see, and the guarded queries that it must accept.
 * Nothing here runs: no repository bean is created, and no class is a bean.
 */
final class BoardAudienceReaderFixtures {
    private BoardAudienceReaderFixtures() {}

    @NoRepositoryBean
    interface Checks extends CrudRepository<ReviewCheck, UUID>, Joined {
        /** A table of review content after a LATERAL item in the FROM list. */
        @Query(
                value = "SELECT r.* FROM generate_series(1, 1) g, LATERAL (SELECT 1) l, review_check r",
                nativeQuery = true)
        List<ReviewCheck> afterLateral();

        /** A guarded piece beside an unguarded one. */
        @Query(
                value = "SELECT r.* FROM review_check r WHERE " + BoardAudience.CHECK
                        + " UNION SELECT r.* FROM review_check r",
                nativeQuery = true)
        List<ReviewCheck> besideAUnion();

        /** The check fragment on a table that the query names another way than r. */
        @Query(value = "SELECT s.* FROM review_check s WHERE " + BoardAudience.CHECK, nativeQuery = true)
        List<ReviewCheck> onAnotherAlias();

        @Query(value = "SELECT r.* FROM review_check r WHERE " + BoardAudience.CHECK, nativeQuery = true)
        List<ReviewCheck> guarded();
    }

    @NoRepositoryBean
    interface Pieces extends CrudRepository<Feedback, UUID> {
        /** {@link FeedbackAudience#SHOWN} with another audience: the two differ only in the literal. */
        @Query(value = "SELECT f.* FROM feedback f WHERE (f.audience = 'BOARD')", nativeQuery = true)
        List<Feedback> ofABoard();

        @Query(value = "SELECT f.* FROM feedback f WHERE " + FeedbackAudience.SHOWN, nativeQuery = true)
        List<Feedback> guarded();

        @Query(value = "SELECT f.* FROM feedback f WHERE " + BoardAudience.FEEDBACK_READABLE, nativeQuery = true)
        List<Feedback> publicDestinations();

        @Query(
                value = "SELECT f.* FROM feedback f WHERE f.destination IN ('ON_WORK','CONVERSATION')",
                nativeQuery = true)
        List<Feedback> withConversation();
    }

    /** A repository that a caller holds through an interface of its own. */
    @NoRepositoryBean
    interface Lookup extends Checks {}

    /** A query interface whose implementation runs the query. */
    interface Joined {
        long joined();
    }

    static final class JoinedImpl implements Joined {
        private final JdbcClient jdbc;

        JoinedImpl(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public long joined() {
            return jdbc.sql("SELECT count(*) FROM review_check r JOIN finding s ON s.check_id = r.id")
                    .query(Long.class)
                    .single();
        }
    }

    /** A store outside any repository. */
    static final class Store {
        private final JdbcClient jdbc;

        Store(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }

        long count() {
            return jdbc.sql("SELECT count(*) FROM feedback").query(Long.class).single();
        }

        static void criteria(CriteriaQuery<ReviewCheck> query) {
            query.select(query.from(ReviewCheck.class));
        }
    }

    /** An inherited read through an interface that extends the repository. */
    static final class Caller {
        private final Lookup lookup;

        Caller(Lookup lookup) {
            this.lookup = lookup;
        }

        Optional<ReviewCheck> read(UUID id) {
            return lookup.findById(id);
        }
    }
}
