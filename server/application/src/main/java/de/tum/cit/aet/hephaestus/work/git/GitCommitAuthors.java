package de.tum.cit.aet.hephaestus.work.git;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitCommitAuthors {
    private final JdbcClient jdbc;

    record Authors(PersonIdentity primary, Set<PersonIdentity> all) {}

    Map<String, Authors> authors(RepositoryKey key, List<CommitDetails> commits) {
        var authors = new HashMap<String, Authors>();
        var contributors = new HashMap<String, Set<PersonIdentity>>();
        var erased = new HashSet<String>();
        jdbc.sql("""
                SELECT c.sha, c.authored_text_erased OR c.author_erased OR
                      public.person_identity_erased(u.provider_id,CAST(u.native_id AS text),'') AS erased,
                      u.provider_id,u.native_id,u.id=c.author_id AS primary_author
                FROM public.git_commit c
                JOIN LATERAL (
                    SELECT c.author_id AS user_id UNION
                    SELECT other.user_id FROM public.commit_contributor other WHERE other.commit_id=c.id
                ) people ON true
                JOIN public."user" u ON u.id=people.user_id
                WHERE c.repository_id=? AND c.sha=ANY(?)
                """)
                .params(
                        key.repositoryId(),
                        new SqlArrayValue(
                                "text", commits.stream().map(CommitDetails::sha).toArray()))
                .query((row, index) -> {
                    String sha = row.getString("sha");
                    if (row.getBoolean("erased")) erased.add(sha);
                    else {
                        var writer = new PersonIdentity(row.getLong("provider_id"), row.getString("native_id"), null);
                        var people = contributors.computeIfAbsent(sha, ignored -> new HashSet<>());
                        people.add(writer);
                        if (row.getBoolean("primary_author")) authors.put(sha, new Authors(writer, people));
                    }
                    return sha;
                })
                .list();
        erased.forEach(authors::remove);
        return authors;
    }
}
