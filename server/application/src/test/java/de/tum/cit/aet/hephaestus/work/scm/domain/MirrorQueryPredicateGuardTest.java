package de.tum.cit.aet.hephaestus.work.scm.domain;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;

/**
 * Guards the ways a mirror query silently counts or returns rows it should not.
 *
 * <p><b>Why this asserts on the query text rather than on returned rows.</b> The defects live
 * entirely in JPQL semantics, and neither tier that could execute JPQL catches them cheaply: unit
 * tests mock the repository interface, so a mock returns whatever the test stubs regardless of what
 * the {@code @Query} says, and the integration tier needs a live Postgres. The predicates are
 * therefore verified where they are actually written. A missing predicate fails here, in the tier
 * every contributor runs first, instead of surfacing as a wrong number in the product.
 */
class MirrorQueryPredicateGuardTest extends BaseUnitTest {

    @Nested
    @DisplayName("tombstoned-parent exclusion")
    class TombstonedParents {

        /**
         * Sub-entity rows carry no tombstone of their own — they go away with the issue or pull
         * request they hang off, so the parent's {@code deletedAt} is the only signal there is.
         * Counting children of a tombstoned parent reintroduces on the child row exactly the
         * permanent inflation the deletion sweep removes from the parent: the admin would watch an
         * issue count fall while its comment count stayed put.
         *
         * <p>Commits are deliberately absent: they hang off the repository directly, not off a
         * tombstonable issue or pull request, so there is no parent tombstone to honour.
         */
        @Test
        void everySyncStatusSubEntityCountExcludesChildrenOfTombstonedParents() {
            record Guarded(Class<?> repository, String parentPath) {}

            List<Guarded> guarded = List.of(
                    new Guarded(IssueCommentRepository.class, "c.issue"),
                    new Guarded(PullRequestReviewRepository.class, "r.pullRequest"),
                    new Guarded(PullRequestReviewCommentRepository.class, "c.pullRequest"));

            for (Guarded entry : guarded) {
                String jpql = normalize(queryOf(entry.repository(), "countGroupedByRepositoryIds"));

                assertThat(jpql)
                        .as(
                                "%s.countGroupedByRepositoryIds must exclude rows whose parent is tombstoned "
                                        + "(%s.deletedAt IS NULL), consistent with the issue and pull-request counts",
                                entry.repository().getSimpleName(), entry.parentPath())
                        .contains(entry.parentPath() + ".deletedAt IS NULL");
            }
        }

        /**
         * The exclusion must not cost a query. Each predicate rides the parent association the
         * grouping already joins, so the read model stays at one grouped statement per entity class
         * for the whole connection rather than one per repository.
         */
        @Test
        void theExclusionStaysInsideTheExistingGroupedQuery() {
            String jpql = normalize(queryOf(IssueCommentRepository.class, "countGroupedByRepositoryIds"));

            assertThat(jpql).contains("GROUP BY");
            assertThat(countOccurrences(jpql, "SELECT"))
                    .as("exactly one SELECT: the grouped count, with no correlated subquery added by the tombstone"
                            + " filter")
                    .isEqualTo(1);
        }
    }

    private static String queryOf(Class<?> repository, String methodName) {
        for (Method method : repository.getDeclaredMethods()) {
            if (!methodName.equals(method.getName())) {
                continue;
            }
            Query query = method.getAnnotation(Query.class);
            assertThat(query)
                    .as("%s.%s must carry an explicit @Query", repository.getSimpleName(), methodName)
                    .isNotNull();
            return query.value();
        }
        throw new AssertionError(repository.getSimpleName() + " declares no " + methodName);
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int from = 0;
        int at;
        while ((at = haystack.indexOf(needle, from)) >= 0) {
            count++;
            from = at + needle.length();
        }
        return count;
    }

    /** Collapses the whitespace a text block adds so predicates match regardless of line wrapping. */
    private static String normalize(String jpql) {
        return jpql.replaceAll("\\s+", " ").trim();
    }
}
