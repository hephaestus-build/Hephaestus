package de.tum.cit.aet.hephaestus.work.scm.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.StillMatchingJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({
    "git_repository_history",
    "user",
    "organization_membership",
    "team_membership",
    "repository_collaborator",
    "issue_assignee",
    "pull_request_requested_reviewers",
    "organization",
    "team",
    "team_repository_permission",
    "repository",
    "milestone",
    "issue_comment",
    "pull_request_review",
    "pull_request_review_comment",
    "issue",
    "pull_request_review_thread",
    "git_commit",
    "commit_contributor",
    "commit_identity_change",
    "commit_file_change",
    "git_commit_authored_content",
    "git_commit_committer",
    "issue_merger"
})
public class ScmPersonDataCatalog implements PersonDataCatalog {
    /** Starts the stand-in for the login of an erased person. No provider login holds a colon. */
    static final String ERASED_LOGIN = "erased:";

    private static final String GIT_COMMIT_COLUMNS =
            "id,sha,message,message_body,html_url,authored_at,committed_at,additions,deletions,changed_files,"
                    + "author_email,signature_valid,authored_by_committer,committed_via_web,parent_count,last_sync_at,"
                    + "created_at,updated_at,repository_id,author_id,signature_state,signature_was_signed_by_github,"
                    + "parent_shas,status_check_rollup_state,git_details_captured_at";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new GitRepositoryHistoryPersonDataStore(jdbc, mapper),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "user",
                        "user",
                        "t.id = ANY(:users)",
                        "id,created_at,updated_at,avatar_url,email,html_url,login,name,type,native_id,provider_id",
                        "id",
                        "login='" + ERASED_LOGIN + "'||t.id::text,name=NULL,email=NULL,avatar_url='',html_url=''",
                        700),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "organization_membership",
                        "organization_membership",
                        "t.user_id = ANY(:users)",
                        "organization_id,user_id,role",
                        "organization_id,user_id",
                        "",
                        100),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "team_membership",
                        "team_membership",
                        "t.user_id = ANY(:users)",
                        "role,user_id,team_id",
                        "user_id,team_id",
                        "",
                        100),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "repository_collaborator",
                        "repository_collaborator",
                        "t.user_id = ANY(:users)",
                        "repository_id,user_id,permission",
                        "repository_id,user_id",
                        "",
                        100),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "issue_assignee",
                        "issue_assignee",
                        "t.user_id = ANY(:users)",
                        "issue_id,user_id",
                        "issue_id,user_id",
                        "",
                        100),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "pull_request_requested_reviewers",
                        "pull_request_requested_reviewers",
                        "t.user_id = ANY(:users)",
                        "pull_request_id,user_id,review_state",
                        "pull_request_id,user_id",
                        "",
                        100),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "organization",
                        "organization",
                        "FALSE",
                        "id,created_at,updated_at,avatar_url,native_id,html_url,login,name,last_sync_at,provider_id",
                        "id",
                        "",
                        0),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "team",
                        "team",
                        "FALSE",
                        "id,name,created_at,description,html_url,last_sync_at,organization_id,parent_id,privacy,updated_at,native_id,provider_id,slug",
                        "id",
                        "",
                        0),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "team_repository_permission",
                        "team_repository_permission",
                        "FALSE",
                        "permission,repository_id,team_id",
                        "repository_id,team_id",
                        "",
                        0),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "repository",
                        "repository",
                        "FALSE",
                        "id,created_at,updated_at,default_branch,description,html_url,is_archived,is_disabled,is_private,name,name_with_owner,pushed_at,visibility,organization_id,last_sync_at,native_id,provider_id",
                        "id",
                        "",
                        0),
                // The item text stores mark each row they redact. The mark never clears, and the database gives a
                // marked row the same redaction on every later write (#6208). Each redaction is idempotent, so it runs
                // again on a later pass of a request, and the restricted-identity sweep runs it on a racing write.
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "milestone",
                        "milestone",
                        "t.creator_id = ANY(:users)",
                        "id,created_at,updated_at,closed_at,due_on,html_url,number,state,title,creator_id,repository_id,description,closed_issues_count,open_issues_count,last_sync_at,native_id,provider_id",
                        "id",
                        "creator_id=NULL,title='Erased work',description=NULL,html_url=NULL,authored_text_erased=TRUE",
                        250,
                        true),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "issue_comment",
                        "issue_comment",
                        "t.author_id = ANY(:users)",
                        "id,created_at,updated_at,author_association,html_url,author_id,issue_id,body,native_id,provider_id",
                        "id",
                        "author_id=NULL,body=NULL,authored_text_erased=TRUE",
                        200,
                        true),
                // GitLab has no review object, so its sync derives a review's native_id from the reviewer's GitLab user
                // ID. The review trigger therefore also gives a GitLab review the ID -id when this redaction marks it:
                // sync IDs are never negative, and the primary key is unique, so the new ID derives from no one and
                // collides with nothing (#6209). A GitHub review keeps the ID that GitHub issued. The trigger owns the
                // rule because it reads identity_provider, which the integration core owns.
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "pull_request_review",
                        "pull_request_review",
                        "t.author_id = ANY(:users)",
                        "id,commit_id,html_url,is_dismissed,state,submitted_at,author_id,pull_request_id,body,created_at,"
                                + "updated_at,author_can_push_to_repository,native_id,provider_id",
                        "id",
                        "author_id=NULL,body=NULL,authored_text_erased=TRUE",
                        200,
                        true),
                // diff_hunk stays: it is the repository code that the comment points at, not the commenter's words.
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "pull_request_review_comment",
                        "pull_request_review_comment",
                        "t.author_id = ANY(:users)",
                        "id,created_at,updated_at,author_association,commit_id,html_url,line,original_commit_id,original_line,original_start_line,path,start_line,author_id,pull_request_id,review_id,thread_id,in_reply_to_id,body,diff_hunk,outdated,native_id,provider_id,side,start_side",
                        "id",
                        "author_id=NULL,body=NULL,authored_text_erased=TRUE",
                        200,
                        true),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "issue",
                        "issue",
                        "t.author_id = ANY(:users)",
                        "issue_type,id,created_at,updated_at,closed_at,comments_count,html_url,is_locked,number,state,title,additions,changed_files,commits,deletions,is_draft,is_merged,merged_at,author_id,milestone_id,repository_id,merged_by_id,last_sync_at,state_reason,body,parent_issue_id,sub_issues_total,sub_issues_completed,sub_issues_percent_completed,issue_type_id,merge_state_status,mergeable,review_decision,head_ref_name,head_ref_oid,base_ref_name,base_ref_oid,native_id,provider_id,merge_commit_sha,deleted_at,head_check_sha,head_check_state,reviewers_observed_at,head_check_observed_at,discussions_observed_at,read_whole_at,commits_read_head,commits_unlisted_head",
                        "id",
                        "author_id=NULL,body=NULL,title='Erased work',html_url=NULL,authored_text_erased=TRUE",
                        250,
                        true),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "pull_request_review_thread",
                        "pull_request_review_thread",
                        "t.resolved_by_id = ANY(:users)",
                        "id,created_at,updated_at,state,pull_request_id,root_comment_id,node_id,path,line,start_line,side,start_side,outdated,collapsed,resolved_by_id,native_id,provider_id,commit_sha,original_commit_sha,resolved_at,resolution_changed_at",
                        "id",
                        "resolved_by_id=NULL",
                        200),
                // A commit has a mark for its message, its author and its committer. The marks keep what each redaction
                // removed out of every later write (#6850). So an author or committer who is another person by now gets
                // none.
                new CommitPersonDataStore(
                        jdbc,
                        mapper,
                        "git_commit",
                        "git_commit",
                        "t.author_id = ANY(:users) OR (t.author_id IS NULL AND "
                                + contributorRow("AUTHOR", "author_email") + ")",
                        GIT_COMMIT_COLUMNS,
                        "id",
                        "author_id=NULL,author_email=NULL,message='',message_body=NULL,signature_signer_login=NULL,"
                                + "author_erased=TRUE",
                        250,
                        unlinkedOrTheirs("t.author_id")) {
                    // The signer of a commit that the person authored can be another person, such as the committer.
                    // A person export shows the signer only when it is one of the person's logins on that provider.
                    @Override
                    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                        String own = "EXISTS(SELECT 1 FROM \"user\" u JOIN repository r ON r.provider_id=u.provider_id"
                                + " WHERE r.id=t.repository_id AND u.id = ANY(" + userIds(frozenScope) + ")"
                                + " AND lower(u.login)=lower(t.signature_signer_login))";
                        return querySelected(
                                        Arrays.stream(GIT_COMMIT_COLUMNS.split(","))
                                                        .map(column -> "'" + column + "',t." + column)
                                                        .collect(Collectors.joining(",", "jsonb_build_object(", ","))
                                                + "'signature_signer_login',CASE WHEN " + own
                                                + " THEN t.signature_signer_login END)::text",
                                        "git_commit t",
                                        selection)
                                .stream()
                                .sorted(Comparator.comparing(
                                        row -> row.path("id").asString()))
                                .toList();
                    }
                },
                new CommitPersonDataStore(
                        jdbc,
                        mapper,
                        "commit_contributor",
                        "commit_contributor",
                        "t.user_id = ANY(:users)",
                        "id,commit_id,user_id,role,name,email,ordinal",
                        "id",
                        "",
                        200,
                        unlinkedOrTheirs("t.user_id")),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "commit_identity_change",
                        "commit_identity_change",
                        "t.old_user_id = ANY(:users) OR t.new_user_id = ANY(:users)",
                        "id,target,row_id,old_user_id,new_user_id,outcome,changed_at",
                        "id",
                        "",
                        195),
                new CommitPersonDataStore(
                        jdbc,
                        mapper,
                        "commit_file_change",
                        "commit_file_change",
                        "t.commit_id IN (SELECT id FROM git_commit WHERE author_id = ANY(:users)) OR t.commit_id IN (SELECT commit_id FROM commit_contributor WHERE user_id = ANY(:users) AND role IN ('AUTHOR','CO_AUTHOR'))",
                        "id,filename,change_type,additions,deletions,changes,previous_filename,commit_id",
                        "id",
                        "",
                        190,
                        // The step before this one decided whose text it is. A link that changed since then must not
                        // take the list of a commit that keeps its message.
                        "t.commit_id IN (SELECT c.id FROM git_commit c WHERE c.authored_text_erased)"),
                new CommitPersonDataStore(
                        jdbc,
                        mapper,
                        "git_commit_authored_content",
                        "git_commit",
                        "t.author_id = ANY(:users) OR t.id IN (SELECT commit_id FROM commit_contributor WHERE user_id = ANY(:users) AND role IN ('AUTHOR','CO_AUTHOR'))",
                        "id,sha,repository_id,message,message_body,authored_at,committed_at",
                        "id",
                        "message='',message_body=NULL,authored_text_erased=TRUE",
                        180,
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
                        jdbc,
                        mapper,
                        "git_commit_committer",
                        "git_commit",
                        "t.committer_id = ANY(:users) OR (t.committer_id IS NULL AND "
                                + contributorRow("COMMITTER", "committer_email") + ")",
                        "id,sha,repository_id,committer_id,committer_email,signature_signer_login,committed_at",
                        "id",
                        // The signer is the committer when the committer signed someone else's commit.
                        "committer_id=NULL,committer_email=NULL,signature_signer_login=NULL,committer_erased=TRUE",
                        250,
                        unlinkedOrTheirs("t.committer_id")),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "issue_merger",
                        "issue",
                        "t.merged_by_id = ANY(:users)",
                        "id,native_id,provider_id,repository_id,merged_by_id,merged_at",
                        "id",
                        "merged_by_id=NULL",
                        250));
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
        private final NamedParameterJdbcTemplate jdbc;
        private final String table;
        private final boolean deletes;
        private final boolean clearsSigner;
        private final String stillTheirs;

        CommitPersonDataStore(
                NamedParameterJdbcTemplate jdbc,
                ObjectMapper mapper,
                String store,
                String table,
                String predicate,
                String columns,
                String keys,
                String redaction,
                int order,
                String stillTheirs) {
            super(jdbc, mapper, store, table, predicate, columns, keys, redaction, order);
            this.jdbc = jdbc;
            this.table = table;
            this.deletes = redaction.isEmpty();
            this.clearsSigner = redaction.contains("signature_signer_login=NULL");
            this.stillTheirs = stillTheirs;
        }

        /** The mark of a commit can remove a selected row before its own step does, and the receipt counts that row. */
        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            long erased = eraseSelectedWhere(selection, frozenScope, stillTheirs);
            if (clearsSigner) clearSigner(selection, frozenScope);
            return deletes
                    ? selection.rows().size()
                            - querySelected("'1'", table + " t", selection).size()
                    : erased;
        }

        /**
         * Clears the person's login as the signer of every commit of their provider: no selection holds a commit that
         * they only signed. The restriction can have emptied their profile by now, so the names of the request find the
         * login. They also hold names that are no login, so a login that another stored person has now stays.
         *
         * <p>A corrected link moves the author or the committer of a selected commit, but not the signer, who can be the
         * erased person under an earlier login. So a selected commit keeps only the login of a person whom it still
         * links. The receipt counts neither.
         */
        private void clearSigner(PersonDataSelection selection, PersonScope scope) {
            var commits = selection.rows().stream()
                    .map(row ->
                            Long.valueOf(Objects.requireNonNull(row.columns().get("id"))))
                    .toArray();
            jdbc.update(
                    """
                    UPDATE git_commit c SET signature_signer_login = NULL
                    FROM repository r
                    WHERE r.id = c.repository_id AND c.signature_signer_login IS NOT NULL
                      AND ((lower(c.signature_signer_login) IN (SELECT lower(name) FROM unnest(:names) name)
                            AND EXISTS (SELECT 1 FROM "user" person
                                WHERE person.id = ANY(:users) AND person.provider_id = r.provider_id)
                            AND NOT EXISTS (SELECT 1 FROM "user" other
                                WHERE other.id <> ALL(:users) AND other.provider_id = r.provider_id
                                  AND lower(other.login) = lower(c.signature_signer_login)))
                        OR (c.id = ANY(:commits)
                            AND NOT EXISTS (SELECT 1 FROM "user" linked
                                WHERE linked.id IN (c.author_id, c.committer_id)
                                  AND lower(linked.login) = lower(c.signature_signer_login))))
                    """,
                    Map.of(
                            "commits",
                            new SqlArrayValue("bigint", commits),
                            "users",
                            new SqlArrayValue("bigint", scope.userIds().toArray()),
                            "names",
                            new SqlArrayValue("text", scope.names().toArray())));
        }
    }
}
