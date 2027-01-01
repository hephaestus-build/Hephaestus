package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitCommitAuthors {
    private final JdbcClient jdbc;

    record Authors(PersonIdentity primary, Set<PersonIdentity> all) {}

    @Transactional(readOnly = true)
    public Map<String, Authors> authors(RepositoryKey key, List<CommitDetails> commits) {
        return bySha(key, commits.stream().map(CommitDetails::sha).toList());
    }

    /** Do not give the caller a partial history if erasure or missing attribution hides a commit. */
    @Transactional(readOnly = true)
    public boolean readable(RepositoryKey key, List<String> shas) {
        return shas.isEmpty() || bySha(key, shas).keySet().containsAll(shas);
    }

    private Map<String, Authors> bySha(RepositoryKey key, List<String> shas) {
        var authors = new HashMap<String, Authors>();
        var contributors = new HashMap<String, Set<PersonIdentity>>();
        var erased = new HashSet<String>();
        jdbc.sql("""
                SELECT gc.sha, gc.authored_text_erased OR gc.author_erased OR
                      public.person_identity_erased(u.server_id,u.provider_user_key,'') AS erased,
                      u.server_id,u.native_number,u.id=gc.author_id AS primary_author
                FROM public.git_commit gc
                JOIN LATERAL (
                    SELECT gc.author_id AS user_id UNION
                    SELECT other.user_id FROM public.commit_contributor other WHERE other.commit_id=gc.id
                ) people ON true
                JOIN public.provider_user u ON u.id=people.user_id
                WHERE gc.repository_id=? AND gc.sha=ANY(?)
                  AND EXISTS (SELECT 1\s""" + ScmItemQueryRepository.ROOTS + """
                    WHERE root.workspace_id=? AND root.removed_at IS NULL AND place.id=gc.repository_id)
                """)
                .params(key.repositoryId(), new SqlArrayValue("text", shas.toArray()), key.workspaceId())
                .query((row, index) -> {
                    String sha = row.getString("sha");
                    if (row.getBoolean("erased")) erased.add(sha);
                    else {
                        var writer = new PersonIdentity(row.getLong("server_id"), row.getString("native_number"), null);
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
