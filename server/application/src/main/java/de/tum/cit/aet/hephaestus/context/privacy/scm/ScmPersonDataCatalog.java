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
@PersonDataStores({
    "git_repository_history",
    "provider_user",
    "git_commit",
    "commit_contributor",
    "commit_identity_change",
    "commit_file_change",
    "git_commit_authored_content",
    "git_commit_committer"
})
public class ScmPersonDataCatalog implements PersonDataCatalog.WorkStores {
    /** Starts the stand-in for the login of an erased person. No provider login holds a colon. */
    static final String ERASED_LOGIN = "erased:";

    private static final String GIT_COMMIT_COLUMNS =
            "id,sha,message,message_body,html_url,authored_at,committed_at,additions,deletions,changed_files,"
                    + "author_email,parent_count,last_sync_at,created_at,updated_at,repository_id,author_id,"
                    + "parent_shas,git_details_captured_at";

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
                // A commit has a mark for its message, its author and its committer. The marks keep what each redaction
                // removed out of every later write (#6850). So an author or committer who is another person by now gets
                // none.
                new CommitPersonDataStore(
                        commitEmails,
                        jdbc,
                        mapper,
                        "git_commit",
                        "git_commit",
                        "t.author_id = ANY(:users) OR (t.author_id IS NULL AND "
                                + contributorRow("AUTHOR", "author_email") + ")",
                        GIT_COMMIT_COLUMNS,
                        "id",
                        "author_id=NULL,author_email=NULL,message='',message_body=NULL,author_erased=TRUE",
                        unlinkedOrTheirs("t.author_id")) {
                    // No selection names these commits. Every preparation runs before the first step of any store.
                    @Override
                    public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {
                        commitEmails.removeUnlinked(frozenScope);
                    }
                },
                new CommitPersonDataStore(
                        commitEmails,
                        jdbc,
                        mapper,
                        "commit_contributor",
                        "commit_contributor",
                        "t.user_id = ANY(:users)",
                        "id,commit_id,user_id,role,name,email,ordinal",
                        "id",
                        "",
                        unlinkedOrTheirs("t.user_id")),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "commit_identity_change",
                        "commit_identity_change",
                        "t.old_user_id = ANY(:users) OR t.new_user_id = ANY(:users)",
                        "id,target,row_id,old_user_id,new_user_id,outcome,changed_at",
                        "id",
                        ""),
                new CommitPersonDataStore(
                        commitEmails,
                        jdbc,
                        mapper,
                        "commit_file_change",
                        "commit_file_change",
                        "t.commit_id IN (SELECT id FROM git_commit WHERE author_id = ANY(:users)) OR t.commit_id IN (SELECT commit_id FROM commit_contributor WHERE user_id = ANY(:users) AND role IN ('AUTHOR','CO_AUTHOR'))",
                        "id,filename,change_type,additions,deletions,changes,previous_filename,commit_id",
                        "id",
                        "",
                        // The step before this one decided whose text it is. A link that changed since then must not
                        // take the list of a commit that keeps its message.
                        "t.commit_id IN (SELECT c.id FROM git_commit c WHERE c.authored_text_erased)"),
                new CommitPersonDataStore(
                        commitEmails,
                        jdbc,
                        mapper,
                        "git_commit_authored_content",
                        "git_commit",
                        "t.author_id = ANY(:users) OR t.id IN (SELECT commit_id FROM commit_contributor WHERE user_id = ANY(:users) AND role IN ('AUTHOR','CO_AUTHOR'))",
                        "id,sha,repository_id,message,message_body,authored_at,committed_at",
                        "id",
                        "message='',message_body=NULL,authored_text_erased=TRUE",
                        stillTheirText("t")) {
                    // The message of a commit that the person only co-authored is its author's text: a person export
                    // names that commit without it.
                    @Override
                    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                        String authored = "t.author_id = ANY(" + userIds(frozenScope) + ")";
                        return querySelected(
                                        "jsonb_build_object('id',t.id,'sha',t.sha,'repository_id',t.repository_id,"
                                                + "'message',CASE WHEN " + authored + " THEN t.message END,"
                                                + "'message_body',CASE WHEN " + authored + " THEN t.message_body END,"
                                                + "'authored_at',t.authored_at,'committed_at',t.committed_at)::text",
                                        "git_commit t",
                                        selection)
                                .stream()
                                .sorted(Comparator.comparing(
                                        row -> row.path("id").asString()))
                                .toList();
                    }
                },
                new CommitPersonDataStore(
                        commitEmails,
                        jdbc,
                        mapper,
                        "git_commit_committer",
                        "git_commit",
                        "t.committer_id = ANY(:users) OR (t.committer_id IS NULL AND "
                                + contributorRow("COMMITTER", "committer_email") + ")",
                        "id,sha,repository_id,committer_id,committer_email,committed_at",
                        "id",
                        "committer_id=NULL,committer_email=NULL,committer_erased=TRUE",
                        unlinkedOrTheirs("t.committer_id")));
    }

    /**
     * The person's contributor row in {@code role} with the commit's own email. GitLab matches an email there without
     * case, but not on the commit, so it can link only that row. Another email on the commit is another person's.
     */
    private static String contributorRow(String role, String commitEmail) {
        return "EXISTS (SELECT 1 FROM commit_contributor actor WHERE actor.commit_id = t.id"
                + " AND actor.user_id = ANY(:users) AND actor.role = '" + role + "'"
                + " AND (t." + commitEmail + " IS NULL OR lower(actor.email) = lower(t." + commitEmail + ")))";
    }

    /** The person's SCM user ids as an SQL array literal. Each id is a number, so the literal holds no input text. */
    private static String userIds(PersonScope scope) {
        return scope.userIds().stream().map(String::valueOf).collect(Collectors.joining(",", "ARRAY[", "]::bigint[]"));
    }

    /** The linked person, or nobody: a link that was cleared since the selection can still be the erased person's. */
    private static String unlinkedOrTheirs(String link) {
        return "(" + link + " IS NULL OR " + link + " = ANY(:users))";
    }

    /** Whether the person can still be the author or a co-author of the commit with this alias. */
    private static String stillTheirText(String commit) {
        return "(" + unlinkedOrTheirs(commit + ".author_id")
                + " OR EXISTS (SELECT 1 FROM commit_contributor writer WHERE writer.commit_id = " + commit + ".id"
                + " AND writer.role IN ('AUTHOR','CO_AUTHOR') AND " + unlinkedOrTheirs("writer.user_id") + "))";
    }

    /**
     * A store of commit data. An erasure can wait between its selection and its steps, and a corrected link can give a
     * selected row to another person in that time. That row stays. The selection predicate cannot decide this, because
     * an earlier step deletes the contributor rows that it reads.
     */
    private static class CommitPersonDataStore extends JdbcPersonDataStore {
        private final CommitEmailErasure commits;
        private final String table;
        private final boolean deletes;
        private final String stillTheirs;

        CommitPersonDataStore(
                CommitEmailErasure commits,
                NamedParameterJdbcTemplate jdbc,
                ObjectMapper mapper,
                String store,
                String table,
                String predicate,
                String columns,
                String keys,
                String redaction,
                String stillTheirs) {
            super(jdbc, mapper, store, table, predicate, columns, keys, redaction);
            this.commits = commits;
            this.table = table;
            this.deletes = redaction.isEmpty();
            this.stillTheirs = stillTheirs;
        }

        /** The mark of a commit can remove a selected row before its own step does, and the receipt counts that row. */
        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            String commitId = table.equals("git_commit") ? "t.id" : "t.commit_id";
            commits.lock(querySelected("DISTINCT " + commitId, table + " t", selection).stream()
                    .map(JsonNode::asLong)
                    .toList());
            long erased = eraseSelectedWhere(selection, frozenScope, stillTheirs);
            return deletes
                    ? selection.rows().size()
                            - querySelected("'1'", table + " t", selection).size()
                    : erased;
        }
    }
}
