package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Who contributed to one stored piece of work. Each read but {@link #addressOwners} is keyed by the id of that work or
 * of its repository, which the caller has already resolved within the workspace (ADR 0077).
 */
public interface ScmContributorQueryRepository extends Repository<Issue, Long> {
    @Query(value = """
        SELECT c.author_id FROM issue_comment c WHERE c.issue_id=:id AND c.author_id IS NOT NULL
        """, nativeQuery = true)
    List<Long> issueCommentAuthors(@Param("id") long id);

    @Query(value = """
        SELECT c.author_id FROM pull_request_review_comment c WHERE c.pull_request_id=:id AND c.author_id IS NOT NULL
        """, nativeQuery = true)
    List<Long> reviewCommentAuthors(@Param("id") long id);

    @Query(value = """
        SELECT r.author_id FROM pull_request_review r WHERE r.pull_request_id=:id AND r.author_id IS NOT NULL
        """, nativeQuery = true)
    List<Long> reviewAuthors(@Param("id") long id);

    @Query(value = """
        SELECT t.resolved_by_id FROM pull_request_review_thread t WHERE t.pull_request_id=:id AND t.resolved_by_id IS NOT NULL
        """, nativeQuery = true)
    List<Long> threadResolvers(@Param("id") long id);

    @Query(value = """
        SELECT DISTINCT roles.user_id FROM commit_pull_request cp JOIN (SELECT id AS commit_id,author_id AS user_id FROM git_commit UNION ALL SELECT id,committer_id FROM git_commit UNION ALL SELECT commit_id,user_id FROM commit_contributor) roles ON roles.commit_id=cp.commit_id WHERE cp.pull_request_id=:id AND roles.user_id IS NOT NULL
        """, nativeQuery = true)
    List<Long> diffContributors(@Param("id") long id);

    /** Those of {@link #diffContributors} who wrote a commit: a committer alone changed nothing. */
    @Query(value = """
        SELECT DISTINCT roles.user_id FROM commit_pull_request cp JOIN (SELECT id AS commit_id,author_id AS user_id FROM git_commit UNION ALL SELECT commit_id,user_id FROM commit_contributor WHERE role<>'COMMITTER') roles ON roles.commit_id=cp.commit_id WHERE cp.pull_request_id=:id AND roles.user_id IS NOT NULL
        """, nativeQuery = true)
    List<Long> diffAuthors(@Param("id") long id);

    /** One address, in lower case, and a user that a stored commit links to it. */
    interface AddressLink {
        String getSha();

        String getAddress();

        Long getUserId();
    }

    /** The links of these commits themselves. A person can be linked on the commit, on its contributor row, or on both. */
    @Query(value = """
        SELECT c.sha AS sha, LOWER(c.author_email) AS address, c.author_id AS "userId" FROM git_commit c
        WHERE c.repository_id = :repositoryId AND c.sha = ANY(CAST(:shas AS text[]))
          AND c.author_email IS NOT NULL AND c.author_id IS NOT NULL
        UNION
        SELECT c.sha, LOWER(c.committer_email), c.committer_id FROM git_commit c
        WHERE c.repository_id = :repositoryId AND c.sha = ANY(CAST(:shas AS text[]))
          AND c.committer_email IS NOT NULL AND c.committer_id IS NOT NULL
        UNION
        SELECT c.sha, LOWER(p.email), p.user_id FROM git_commit c JOIN commit_contributor p ON p.commit_id = c.id
        WHERE c.repository_id = :repositoryId AND c.sha = ANY(CAST(:shas AS text[])) AND p.user_id IS NOT NULL
        """, nativeQuery = true)
    List<AddressLink> commitLinks(@Param("repositoryId") long repositoryId, @Param("shas") String[] shas);

    /** One address, in lower case, and a user of the provider whose address it is. */
    interface AddressOwner {
        String getAddress();

        Long getUserId();
    }

    /**
     * The users of the provider that own these lower-case addresses: those that any stored commit links to the address,
     * and those whose profile holds it.
     */
    @WorkspaceAgnostic("An address names a person on the provider, and the caller reads only who it is")
    @Query(value = """
        SELECT o.address AS address, o.user_id AS "userId" FROM (
            SELECT LOWER(c.author_email) AS address, c.author_id AS user_id FROM git_commit c
            WHERE LOWER(c.author_email) = ANY(CAST(:addresses AS text[])) AND c.author_id IS NOT NULL
            UNION
            SELECT LOWER(c.committer_email), c.committer_id FROM git_commit c
            WHERE LOWER(c.committer_email) = ANY(CAST(:addresses AS text[])) AND c.committer_id IS NOT NULL
            UNION
            SELECT LOWER(p.email), p.user_id FROM commit_contributor p
            WHERE LOWER(p.email) = ANY(CAST(:addresses AS text[])) AND p.user_id IS NOT NULL
            UNION
            SELECT LOWER(u.email), u.id FROM "user" u
            WHERE u.provider_id = :providerId AND LOWER(u.email) = ANY(CAST(:addresses AS text[]))
        ) o JOIN "user" owner ON owner.id = o.user_id AND owner.provider_id = :providerId
        """, nativeQuery = true)
    List<AddressOwner> addressOwners(@Param("providerId") long providerId, @Param("addresses") String[] addresses);

    @Query(value = "SELECT r.provider_id FROM repository r WHERE r.id = :id", nativeQuery = true)
    long providerOf(@Param("id") long repositoryId);
}
