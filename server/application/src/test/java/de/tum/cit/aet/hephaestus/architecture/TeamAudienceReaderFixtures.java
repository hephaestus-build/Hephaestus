package de.tum.cit.aet.hephaestus.architecture;

import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamAudience;
import jakarta.persistence.criteria.CriteriaQuery;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * One read of each form that {@link TeamAudienceReadersArchTest} must see, and one guarded query that it must accept.
 * Nothing here runs: no repository bean is created, and no class is a bean.
 */
final class TeamAudienceReaderFixtures {
    private TeamAudienceReaderFixtures() {}

    @NoRepositoryBean
    interface Results extends CrudRepository<Result, UUID>, Joined {
        /** A team table after a LATERAL item in the FROM list. */
        @Query(value = "SELECT r.* FROM generate_series(1, 1) g, LATERAL (SELECT 1) l, result r", nativeQuery = true)
        List<Result> afterLateral();

        /** A guarded piece beside an unguarded one. */
        @Query(
                value = "SELECT r.* FROM result r WHERE " + TeamAudience.RESULT + " UNION SELECT r.* FROM result r",
                nativeQuery = true)
        List<Result> besideAUnion();

        /** The result fragment on a table that the query names another way than r. */
        @Query(value = "SELECT s.* FROM result s WHERE " + TeamAudience.RESULT, nativeQuery = true)
        List<Result> onAnotherAlias();

        @Query(value = "SELECT r.* FROM result r WHERE " + TeamAudience.RESULT, nativeQuery = true)
        List<Result> guarded();
    }

    /** A repository that a caller holds through an interface of its own. */
    @NoRepositoryBean
    interface Lookup extends Results {}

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
            return jdbc.sql("SELECT count(*) FROM result r JOIN problem p ON p.result_id = r.id")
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

        static void criteria(CriteriaQuery<Result> query) {
            query.select(query.from(Result.class));
        }
    }

    /** An inherited read through an interface that extends the repository. */
    static final class Caller {
        private final Lookup lookup;

        Caller(Lookup lookup) {
            this.lookup = lookup;
        }

        Optional<Result> read(UUID id) {
            return lookup.findById(id);
        }
    }
}
