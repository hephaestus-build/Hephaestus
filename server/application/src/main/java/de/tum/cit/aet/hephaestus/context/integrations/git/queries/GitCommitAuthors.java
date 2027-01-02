package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitDetails;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitCommitAuthors {
    private final JdbcClient jdbc;

    /** Only a current host answer of no account permits an absent primary writer. */
    public record Authors(@Nullable PersonIdentity primary, Set<PersonIdentity> all) {}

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
                SELECT gc.sha, gc.text_erased OR a.erased OR
                      (u.id IS NOT NULL AND public.person_identity_erased(u.server_id,u.provider_user_key,'')) AS erased,
                      u.server_id,u.provider_user_key,ca.role='AUTHOR' AS primary_author,
                      ca.role='AUTHOR' AND l.source='HOST' AND l.user_id IS NULL AND EXISTS (
                          SELECT FROM git.actor asked JOIN git.account_question q ON q.actor_id=asked.id
                          WHERE asked.repository_id=a.repository_id AND asked.email=a.email AND asked.email<>''
                            AND q.state='NO_ACCOUNT'
                      ) AS unlinked
                FROM git.commit gc
                JOIN git.commit_actor ca ON ca.commit_id=gc.id
                JOIN git.actor a ON a.id=ca.actor_id
                LEFT JOIN git.actor_account l ON l.actor_id=a.id AND l.until IS NULL
                LEFT JOIN public.provider_user u ON u.id=l.user_id
                WHERE gc.repository_id=? AND gc.sha=ANY(?)
                  AND EXISTS (SELECT 1\s""" + ScmItemQueryRepository.ROOTS + """
                    WHERE root.workspace_id=? AND root.removed_at IS NULL AND place.id=gc.repository_id)
                """)
                .params(key.repositoryId(), new SqlArrayValue("text", shas.toArray()), key.workspaceId())
                .query((row, index) -> {
                    String sha = row.getString("sha");
                    if (row.getBoolean("erased")) erased.add(sha);
                    else {
                        var people = contributors.computeIfAbsent(sha, ignored -> new HashSet<>());
                        String account = row.getString("provider_user_key");
                        var writer =
                                account == null ? null : new PersonIdentity(row.getLong("server_id"), account, null);
                        if (writer != null) people.add(writer);
                        if (row.getBoolean("primary_author") && (writer != null || row.getBoolean("unlinked")))
                            authors.put(sha, new Authors(writer, people));
                    }
                    return sha;
                })
                .list();
        erased.forEach(authors::remove);
        authors.replaceAll((sha, by) -> new Authors(by.primary(), Set.copyOf(by.all())));
        return authors;
    }
}
