package de.tum.cit.aet.hephaestus.work.scm.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.StillMatchingJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitEmailErasure;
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
    "user",
    "organization_membership",
    "team_membership",
    "team_inherited_member",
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
    "issue_merger",
    "issue_closer",
    "requested_reviewer_requester",
    "requested_team_requester",
    "resource_reader"
})
public class ScmPersonDataCatalog implements PersonDataCatalog.WorkStores {
    /** Starts the stand-in for the login of an erased person. No provider login holds a colon. */
    static final String ERASED_LOGIN = "erased:";

    private static final String GIT_COMMIT_COLUMNS =
            "id,sha,message,message_body,html_url,authored_at,committed_at,additions,deletions,changed_files,"
                    + "author_email,signature_valid,authored_by_committer,committed_via_web,parent_count,last_sync_at,"
                    + "created_at,updated_at,repository_id,author_id,signature_state,signature_was_signed_by_github,"
                    + "parent_shas,status_check_rollup_state,git_details_captured_at";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final CommitEmailErasure commitEmails;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new GitRepositoryHistoryPersonDataStore(jdbc, mapper),
                new RepositoryReadersPersonDataStore(jdbc, mapper),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "user",
                        "user",
                        "t.id = ANY(:users)",
                        "id,created_at,updated_at,avatar_url,email,html_url,login,name,type,native_id,provider_id",
                        "id",
                        "login='" + ERASED_LOGIN + "'||t.id::text,name=NULL,email=NULL,avatar_url='',html_url=''",
                        false,
                        // The step keeps the emptied row, because the team's work still names its author by it.
                        "t.login<>'" + ERASED_LOGIN + "'||t.id::text OR t.name IS NOT NULL"
                                + " OR t.email IS NOT NULL OR t.avatar_url<>'' OR t.html_url<>''"),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "organization_membership",
                        "organization_membership",
                        "t.user_id = ANY(:users)",
                        "organization_id,user_id,role,native_role,membership_origin,granted_by_group_id,expires_at",
                        "organization_id,user_id",
                        ""),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "team_membership",
                        "team_membership",
                        "t.user_id = ANY(:users)",
                        "role,user_id,team_id,native_role,membership_origin,granted_by_group_id,expires_at",
                        "user_id,team_id",
                        ""),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "team_inherited_member",
                        "team_inherited_member",
                        "t.user_id = ANY(:users)",
                        "user_id,team_id,native_role,granted_by_group_id,expires_at",
                        "user_id,team_id",
                        ""),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "repository_collaborator",
                        "repository_collaborator",
                        "t.user_id = ANY(:users)",
                        "repository_id,user_id,permission",
                        "repository_id,user_id",
                        ""),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "issue_assignee",
                        "issue_assignee",
                        "t.user_id = ANY(:users)",
                        "issue_id,user_id",
                        "issue_id,user_id",
                        ""),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "pull_request_requested_reviewers",
                        "pull_request_requested_reviewers",
                        "t.user_id = ANY(:users)",
                        "pull_request_id,user_id,review_state",
                        "pull_request_id,user_id",
                        ""),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "organization",
                        "organization",
                        "FALSE",
                        "id,created_at,updated_at,avatar_url,native_id,html_url,login,name,last_sync_at,provider_id",
                        "id",
                        ""),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "team",
                        "team",
                        "FALSE",
                        "id,name,created_at,description,html_url,last_sync_at,organization_id,parent_id,privacy,updated_at,native_id,provider_id,slug",
                        "id",
                        ""),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "team_repository_permission",
                        "team_repository_permission",
                        "FALSE",
                        "permission,repository_id,team_id",
                        "repository_id,team_id",
                        ""),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "repository",
                        "repository",
                        "FALSE",
                        "id,created_at,updated_at,default_branch,description,html_url,is_archived,is_disabled,is_private,name,name_with_owner,pushed_at,visibility,organization_id,last_sync_at,native_id,provider_id",
                        "id",
                        ""),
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
                        true),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "issue",
                        "issue",
                        "t.author_id = ANY(:users)",
                        "issue_type,id,created_at,updated_at,closed_at,comments_count,html_url,is_locked,number,state,title,additions,changed_files,commits,deletions,is_draft,is_merged,merged_at,author_id,milestone_id,repository_id,merged_by_id,last_sync_at,state_reason,body,parent_issue_id,sub_issues_total,sub_issues_completed,sub_issues_percent_completed,issue_type_id,merge_state_status,mergeable,review_decision,head_ref_name,head_ref_oid,base_ref_name,base_ref_oid,native_id,provider_id,merge_commit_sha,deleted_at,head_check_sha,head_check_state,reviewers_observed_at,head_check_observed_at,discussions_observed_at,read_whole_at,commits_read_head,commits_unlisted_head,head_pipeline_details",
                        "id",
                        "author_id=NULL,body=NULL,title='Erased work',html_url=NULL,head_pipeline_details=NULL,authored_text_erased=TRUE",
                        true),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "pull_request_review_thread",
                        "pull_request_review_thread",
                        "t.resolved_by_id = ANY(:users)",
                        "id,created_at,updated_at,state,pull_request_id,root_comment_id,node_id,path,line,start_line,side,start_side,outdated,collapsed,resolved_by_id,native_id,provider_id,commit_sha,original_commit_sha,resolved_at,resolution_changed_at",
                        "id",
                        "resolved_by_id=NULL"),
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
                        unlinkedOrTheirs("t.committer_id")),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "issue_merger",
                        "issue",
                        "t.merged_by_id = ANY(:users)",
                        "id,native_id,provider_id,repository_id,merged_by_id,merged_at",
                        "id",
                        "merged_by_id=NULL"),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "issue_closer",
                        "issue",
                        "t.closed_by_id = ANY(:users)",
                        "id,native_id,provider_id,repository_id,closed_by_id,closed_at",
                        "id",
                        "closed_by_id=NULL"),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "requested_reviewer_requester",
                        "pull_request_requested_reviewers",
                        "t.requested_by_id = ANY(:users)",
                        "pull_request_id,user_id,requested_by_id,requested_at",
                        "pull_request_id,user_id",
                        "requested_by_id=NULL"),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "requested_team_requester",
                        "pull_request_requested_team",
                        "t.requested_by_id = ANY(:users)",
                        "pull_request_id,team_id,requested_by_id,requested_at",
                        "pull_request_id,team_id",
                        "requested_by_id=NULL"));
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
