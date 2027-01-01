package de.tum.cit.aet.hephaestus.context.privacy.scm;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.privacy.GitRepositoryHistoryPersonDataStore;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitEmailErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.StillMatchingJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"git.repository_history", "provider_user", "git.actor", "git.actor_account", "git.commit", "git.commit_file"})
public class ScmPersonDataCatalog implements PersonDataCatalog.WorkStores {
    /** Starts the stand-in for the login of an erased person. No provider login holds a colon. */
    static final String ERASED_LOGIN = "erased:";

    private static final String WRITTEN = """
            SELECT ca.commit_id FROM git.commit_actor ca JOIN git.actor_account l ON l.actor_id=ca.actor_id
            WHERE l.until IS NULL AND l.user_id=ANY(:users) AND ca.role IN ('AUTHOR','CO_AUTHOR')
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final CommitEmailErasure commitEmails;
    private final StoredWorkReader stored;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new GitRepositoryHistoryPersonDataStore(jdbc, mapper, stored),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "provider_user",
                        "provider_user",
                        "t.id = ANY(:users)",
                        "id,created_at,updated_at,avatar_url,email,html_url,login,name,type,provider_user_key,provider_team_id,server_id",
                        "id",
                        "login='" + ERASED_LOGIN + "'||t.id::text,name=NULL,email=NULL,avatar_url='',html_url=''",
                        false,
                        // The step keeps the emptied row, because the team's work still names its author by it.
                        "t.login<>'" + ERASED_LOGIN + "'||t.id::text OR t.name IS NOT NULL"
                                + " OR t.email IS NOT NULL OR t.avatar_url<>'' OR t.html_url<>''"),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "git.actor",
                        "git.actor",
                        "t.id IN (SELECT actor_id FROM git.actor_account WHERE until IS NULL AND user_id=ANY(:users))",
                        "id,repository_id,name,email",
                        "id",
                        "name=NULL,email=NULL,erased=true") {
                    @Override
                    public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {
                        commitEmails.removeUnlinked(frozenScope);
                    }

                    @Override
                    public long erase(PersonDataSelection selection, PersonScope scope) {
                        var selected = querySelected("t.id", "git.actor t", selection).stream()
                                .map(JsonNode::asLong)
                                .toList();
                        commitEmails.lockActors(selected);
                        // A correction between selection and erasure can assign the actor to another account.
                        var erasable = commitEmails.stillTheirs(selected, scope.userIds());
                        commitEmails.eraseLocked(erasable);
                        return erasable.size();
                    }
                },
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "git.actor_account",
                        "git.actor_account",
                        "t.user_id=ANY(:users)",
                        "id,actor_id,user_id,source,since,until",
                        "id",
                        "") {
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope scope) {
                        // The actor step also removes its links, including the link that supplied this selection.
                        eraseSelectedStillMatching(selection, scope);
                        return selection.rows().size();
                    }
                },
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "git.commit_file",
                        "git.commit_file",
                        "t.commit_id IN (" + WRITTEN + ")",
                        "id,filename,change_type,additions,deletions,changes,previous_filename,commit_id",
                        "id",
                        "") {
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope scope) {
                        return (long) selection.rows().size()
                                - querySelected("'1'", "git.commit_file t", selection)
                                        .size();
                    }
                },
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "git.commit",
                        "git.commit",
                        "t.id IN (SELECT ca.commit_id FROM git.commit_actor ca JOIN git.actor_account l ON l.actor_id=ca.actor_id"
                                + " WHERE l.until IS NULL AND l.user_id=ANY(:users))",
                        "id,sha,repository_id,message,message_body,authored_at,committed_at",
                        "id",
                        "text_erased=true") {
                    @Override
                    public List<JsonNode> export(PersonDataSelection selection, PersonScope scope) {
                        String roles = " FROM git.commit_actor ca JOIN git.actor_account l ON l.actor_id=ca.actor_id"
                                + " WHERE ca.commit_id=t.id AND l.until IS NULL AND l.user_id=ANY(" + userIds(scope)
                                + ")";
                        String authored = "EXISTS (SELECT" + roles + " AND ca.role='AUTHOR')";
                        return querySelected(
                                        "jsonb_build_object('id',t.id,'sha',t.sha,'repository_id',t.repository_id,"
                                                + "'roles',(SELECT jsonb_agg(jsonb_build_object('actor_id',ca.actor_id,"
                                                + "'role',ca.role,'ordinal',ca.ordinal) ORDER BY ca.role,ca.ordinal)"
                                                + roles + "),"
                                                + "'message',CASE WHEN " + authored + " THEN t.message END,"
                                                + "'message_body',CASE WHEN " + authored + " THEN t.message_body END,"
                                                + "'authored_at',t.authored_at,'committed_at',t.committed_at,"
                                                + "'parents',(SELECT jsonb_agg(p.sha ORDER BY p.ordinal) FROM git.commit_parent p WHERE p.commit_id=t.id),"
                                                + "'additions',t.additions,'deletions',t.deletions,'changed_files',t.changed_files)::text",
                                        "git.commit t",
                                        selection)
                                .stream()
                                .sorted(Comparator.comparing(
                                        row -> row.path("id").asString()))
                                .toList();
                    }

                    @Override
                    public long erase(PersonDataSelection selection, PersonScope scope) {
                        // The actor step marks the message and removes files only for authors and co-authors.
                        return querySelected("""
                                (EXISTS (SELECT FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id
                                    WHERE ca.commit_id=t.id AND a.erased))::text
                                """, "git.commit t", selection).stream()
                                .filter(JsonNode::asBoolean)
                                .count();
                    }
                });
    }

    private static String userIds(PersonScope scope) {
        return scope.userIds().stream().map(String::valueOf).collect(Collectors.joining(",", "ARRAY[", "]::bigint[]"));
    }
}
