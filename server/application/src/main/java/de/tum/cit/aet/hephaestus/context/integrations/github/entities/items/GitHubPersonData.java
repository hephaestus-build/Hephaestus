package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolPersonRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTables;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.StillMatchingJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * What GitHub's own tables hold about a person. The text stores mark each row that they redact. The mark never clears,
 * and the database gives a marked row the same redaction on every later write.
 */
@Component
@ConditionalOnServerRole
class GitHubPersonData implements IntegrationTables, ToolPersonRows {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final List<PersonDataCatalog.Store> rows;

    GitHubPersonData(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.rows = List.of(
                store(
                        "github.organization_member",
                        "organization_member",
                        "user_id",
                        "organization_id,user_id,role",
                        "organization_id,user_id",
                        "",
                        false),
                store(
                        "github.team_member",
                        "team_member",
                        "user_id",
                        "role,user_id,team_id",
                        "user_id,team_id",
                        "",
                        false),
                store(
                        "github.repository_collaborator",
                        "repository_collaborator",
                        "user_id",
                        "repository_id,user_id,permission",
                        "repository_id,user_id",
                        "",
                        false),
                store(
                        "github.issue_assignee",
                        "issue_assignee",
                        "user_id",
                        "issue_id,user_id",
                        "issue_id,user_id",
                        "",
                        false),
                store(
                        "github.pull_request_assignee",
                        "pull_request_assignee",
                        "user_id",
                        "pull_request_id,user_id",
                        "pull_request_id,user_id",
                        "",
                        false),
                store(
                        "github.requested_reviewer",
                        "requested_reviewer",
                        "user_id",
                        "pull_request_id,user_id",
                        "pull_request_id,user_id",
                        "",
                        false),
                store(
                        "github.reviewer_requester",
                        "requested_reviewer",
                        "requested_by_id",
                        "pull_request_id,user_id,requested_by_id,requested_at",
                        "pull_request_id,user_id",
                        "requested_by_id=NULL",
                        false),
                store(
                        "github.team_requester",
                        "requested_team",
                        "requested_by_id",
                        "pull_request_id,team_id,requested_by_id,requested_at",
                        "pull_request_id,team_id",
                        "requested_by_id=NULL",
                        false),
                store(
                        "github.issue_closer",
                        "issue",
                        "closed_by_id",
                        "id,native_id,server_id,repository_id,closed_by_id,closed_at",
                        "id",
                        "closed_by_id=NULL",
                        false),
                store(
                        "github.pull_request_closer",
                        "pull_request",
                        "closed_by_id",
                        "id,native_id,server_id,repository_id,closed_by_id,closed_at",
                        "id",
                        "closed_by_id=NULL",
                        false),
                store(
                        "github.pull_request_merger",
                        "pull_request",
                        "merged_by_id",
                        "id,native_id,server_id,repository_id,merged_by_id,merged_at",
                        "id",
                        "merged_by_id=NULL",
                        false),
                store(
                        "github.review_thread",
                        "review_thread",
                        "resolved_by_id",
                        "id,created_at,updated_at,state,pull_request_id,root_comment_id,node_id,path,line,start_line,side,start_side,outdated,resolved_by_id,native_id,server_id,commit_sha,resolved_at,resolution_changed_at",
                        "id",
                        "resolved_by_id=NULL",
                        false),
                store(
                        "github.comment",
                        "comment",
                        "author_id",
                        "id,created_at,updated_at,html_url,author_id,issue_id,pull_request_id,body,native_id,server_id",
                        "id",
                        "author_id=NULL,body=NULL,authored_text_erased=TRUE",
                        true),
                store(
                        "github.review",
                        "review",
                        "author_id",
                        "id,commit_id,html_url,is_dismissed,state,submitted_at,author_id,pull_request_id,body,created_at,updated_at,native_id,server_id",
                        "id",
                        "author_id=NULL,body=NULL,authored_text_erased=TRUE",
                        true),
                // diff_hunk stays: it is the repository code that the comment points at, not the commenter's words.
                store(
                        "github.review_comment",
                        "review_comment",
                        "author_id",
                        "id,created_at,updated_at,commit_id,html_url,line,original_commit_id,original_line,original_start_line,path,start_line,author_id,pull_request_id,review_id,thread_id,in_reply_to_id,body,diff_hunk,outdated,native_id,server_id,side,start_side",
                        "id",
                        "author_id=NULL,body=NULL,authored_text_erased=TRUE",
                        true),
                store(
                        "github.milestone",
                        "milestone",
                        "creator_id",
                        "id,created_at,updated_at,closed_at,due_on,html_url,number,state,title,creator_id,repository_id,description,last_sync_at,native_id,server_id",
                        "id",
                        "creator_id=NULL,title='Erased work',description=NULL,html_url=NULL,authored_text_erased=TRUE",
                        true),
                store(
                        "github.issue",
                        "issue",
                        "author_id",
                        "id,server_id,native_id,repository_id,number,title,body,html_url,state,state_reason,is_locked,author_id,milestone_id,comments_count,sub_issues_total,sub_issues_completed,issue_type_id,created_at,updated_at,closed_at,last_sync_at,discussions_observed_at,deleted_at",
                        "id",
                        "author_id=NULL,title='Erased work',body=NULL,html_url=NULL,authored_text_erased=TRUE",
                        true),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "github.status_check_rollup_context",
                        "github.status_check_rollup_context",
                        "t.pull_request_id IN (SELECT p.id FROM github.pull_request p WHERE p.author_id = ANY(:users))",
                        "pull_request_id,position,kind,node_id,name,status,conclusion,app_id,app_name,details_url,started_at,completed_at,context,state,target_url,created_at",
                        "pull_request_id,position",
                        ""),
                store(
                        "github.pull_request",
                        "pull_request",
                        "author_id",
                        "id,server_id,native_id,repository_id,number,title,body,html_url,state,is_locked,author_id,merged_by_id,milestone_id,comments_count,draft,merged,merge_commit_sha,head_ref_name,head_sha,base_ref_name,base_sha,additions,deletions,changed_files,commits,merge_state_status,mergeable,review_decision,checks_sha,checks_state,checks_observed_at,rollup_sha,rollup_complete,rollup_observed_at,rollup_awaiting_approval,reviewers_observed_at,discussions_observed_at,commits_read_head,commits_unlisted_head,created_at,updated_at,closed_at,merged_at,read_whole_at,last_sync_at,deleted_at",
                        "id",
                        "author_id=NULL,title='Erased work',body=NULL,html_url=NULL,head_ref_name=NULL,rollup_sha=NULL,rollup_complete=NULL,rollup_observed_at=NULL,rollup_awaiting_approval=NULL,authored_text_erased=TRUE",
                        true));
    }

    private static IntegrationTable.Part nativeRole(
            Map<String, PersonDataCatalog.Store> stores, String name, String... columns) {
        var step = Objects.requireNonNull(stores.get(name));
        return IntegrationTable.custom(
                "The native user key is checked against the frozen erasure selection.", List.of(step), columns);
    }

    @Override
    public List<IntegrationTable> tables() {
        var byName = rows.stream().collect(Collectors.toMap(PersonDataContributor::store, Function.identity()));
        return List.of(
                IntegrationTable.child(
                                "github.comment",
                                nativeRole(byName, "github.comment", "author_id", "body"),
                                IntegrationTable.internal(
                                        "authored_text_erased",
                                        "created_at",
                                        "html_url",
                                        "id",
                                        "issue_id",
                                        "native_id",
                                        "server_id",
                                        "pull_request_id",
                                        "updated_at"))
                        .ownedBy(List.of("id"), List.of("issue_id", "pull_request_id")),
                IntegrationTable.child(
                                "github.milestone",
                                nativeRole(
                                        byName, "github.milestone", "creator_id", "title", "html_url", "description"),
                                IntegrationTable.internal(
                                        "authored_text_erased",
                                        "closed_at",
                                        "created_at",
                                        "due_on",
                                        "id",
                                        "last_sync_at",
                                        "native_id",
                                        "number",
                                        "server_id",
                                        "repository_id",
                                        "state",
                                        "updated_at"))
                        .ownedBy(List.of("id"), List.of("repository_id")),
                IntegrationTable.item(
                                "github.review",
                                nativeRole(byName, "github.review", "author_id", "body"),
                                IntegrationTable.internal(
                                        "authored_text_erased",
                                        "commit_id",
                                        "created_at",
                                        "html_url",
                                        "id",
                                        "is_dismissed",
                                        "native_id",
                                        "server_id",
                                        "pull_request_id",
                                        "state",
                                        "submitted_at",
                                        "updated_at"))
                        .ownedBy(List.of("id"), List.of("pull_request_id")),
                IntegrationTable.child(
                                "github.review_comment",
                                nativeRole(byName, "github.review_comment", "author_id", "body"),
                                IntegrationTable.internal(
                                        "authored_text_erased",
                                        "commit_id",
                                        "created_at",
                                        "diff_hunk",
                                        "html_url",
                                        "id",
                                        "in_reply_to_id",
                                        "line",
                                        "native_id",
                                        "original_commit_id",
                                        "original_line",
                                        "original_start_line",
                                        "outdated",
                                        "path",
                                        "server_id",
                                        "pull_request_id",
                                        "review_id",
                                        "side",
                                        "start_line",
                                        "start_side",
                                        "thread_id",
                                        "updated_at"))
                        .ownedBy(List.of("id"), List.of("pull_request_id")),
                // The connection keeps sync cursors and access proof for the selected path.
                IntegrationTable.connection(
                        "github.connected_repository",
                        IntegrationTable.internal(
                                "id",
                                "labels_synced_at",
                                "milestones_synced_at",
                                "name_with_owner",
                                "repository_synced_at",
                                "workspace_id",
                                "backfill_last_run_at",
                                "collaborators_synced_at",
                                "issue_sync_cursor",
                                "pull_request_sync_cursor",
                                "issue_backfill_high_water_mark",
                                "issue_backfill_checkpoint",
                                "pull_request_backfill_high_water_mark",
                                "pull_request_backfill_checkpoint",
                                "issues_synced_at",
                                "pull_requests_synced_at",
                                "native_id",
                                "historical_backfill_sync_error",
                                "recent_sync_error",
                                "generated_paths",
                                "unavailable_retry_at",
                                "unavailable_since",
                                "backfill_repair_provider_count",
                                "repository_visibility_confirmed_at",
                                "issue_recent_cursor",
                                "issue_recent_window_start",
                                "pull_request_recent_cursor",
                                "pull_request_recent_window_start",
                                "readers_synced_at",
                                "visibility_class",
                                "proof_reason",
                                "proof_state",
                                "proof_generation",
                                "public_observation_at",
                                "proof_generation_at",
                                "proof_changed_at",
                                "proof_connection_id",
                                "proof_access_generation",
                                "connection_id",
                                "server_id")),
                // A tombstone contains only the parent, item kind and provider number.
                IntegrationTable.child(
                                "github.deleted_item", IntegrationTable.internal("repository_id", "kind", "native_id"))
                        .ownedBy(List.of("repository_id", "kind", "native_id"), List.of("repository_id")),
                IntegrationTable.item(
                                "github.issue",
                                nativeRole(byName, "github.issue_closer", "closed_by_id"),
                                nativeRole(byName, "github.issue", "author_id", "title", "html_url", "body"),
                                IntegrationTable.internal(
                                        "authored_text_erased",
                                        "closed_at",
                                        "comments_count",
                                        "created_at",
                                        "deleted_at",
                                        "discussions_observed_at",
                                        "id",
                                        "is_locked",
                                        "issue_type_id",
                                        "last_sync_at",
                                        "milestone_id",
                                        "native_id",
                                        "node_id",
                                        "number",
                                        "server_id",
                                        "repository_id",
                                        "state",
                                        "state_reason",
                                        "sub_issues_completed",
                                        "sub_issues_total",
                                        "updated_at",
                                        "discussion_read_whole"))
                        .ownedBy(List.of("id"), List.of("repository_id")),
                IntegrationTable.child(
                                "github.issue_assignee",
                                nativeRole(byName, "github.issue_assignee", "user_id"),
                                IntegrationTable.internal("issue_id"))
                        .ownedBy(List.of("issue_id", "user_id"), List.of("issue_id")),
                // Only the issue and label keys are stored.
                IntegrationTable.child("github.issue_label", IntegrationTable.internal("issue_id", "label_id"))
                        .ownedBy(List.of("issue_id", "label_id"), List.of("issue_id", "label_id")),
                // The organization defines the issue types. GitHub supplies no individual creator.
                IntegrationTable.child(
                                "github.issue_type",
                                IntegrationTable.internal(
                                        "id",
                                        "name",
                                        "description",
                                        "color",
                                        "is_enabled",
                                        "organization_id",
                                        "last_sync_at",
                                        "native_id"))
                        .ownedBy(List.of("id"), List.of("organization_id")),
                // The path, default branch and description identify the repository. Access is held separately.
                IntegrationTable.child(
                                "github.repository",
                                IntegrationTable.internal(
                                        "id",
                                        "created_at",
                                        "updated_at",
                                        "default_branch",
                                        "description",
                                        "html_url",
                                        "is_archived",
                                        "is_disabled",
                                        "is_private",
                                        "name",
                                        "name_with_owner",
                                        "visibility",
                                        "organization_id",
                                        "last_sync_at",
                                        "native_id",
                                        "server_id",
                                        "metadata_observed_at",
                                        "readers_listed_at",
                                        "readers_generation"))
                        .ownedBy(List.of("id"), List.of("server_id"))
                        .selectedIn("github.connected_repository"),
                IntegrationTable.item(
                                "github.pull_request",
                                nativeRole(byName, "github.pull_request_closer", "closed_by_id"),
                                nativeRole(byName, "github.pull_request_merger", "merged_by_id"),
                                nativeRole(
                                        byName,
                                        "github.pull_request",
                                        "author_id",
                                        "title",
                                        "html_url",
                                        "body",
                                        "head_ref_name"),
                                IntegrationTable.internal(
                                        "additions",
                                        "authored_text_erased",
                                        "base_ref_name",
                                        "base_sha",
                                        "changed_files",
                                        "checks_observed_at",
                                        "checks_sha",
                                        "checks_state",
                                        "closed_at",
                                        "comments_count",
                                        "commits",
                                        "commits_read_head",
                                        "commits_unlisted_head",
                                        "created_at",
                                        "deleted_at",
                                        "deletions",
                                        "discussions_observed_at",
                                        "draft",
                                        "head_sha",
                                        "id",
                                        "is_locked",
                                        "last_sync_at",
                                        "merge_commit_sha",
                                        "merge_state_status",
                                        "mergeable",
                                        "merged",
                                        "merged_at",
                                        "milestone_id",
                                        "native_id",
                                        "node_id",
                                        "number",
                                        "server_id",
                                        "read_whole_at",
                                        "repository_id",
                                        "review_decision",
                                        "reviewers_observed_at",
                                        "reviews_read_whole_at",
                                        "rollup_awaiting_approval",
                                        "rollup_complete",
                                        "rollup_observed_at",
                                        "rollup_sha",
                                        "state",
                                        "updated_at",
                                        "discussion_read_whole"))
                        .ownedBy(List.of("id"), List.of("repository_id")),
                IntegrationTable.child(
                                "github.requested_reviewer",
                                nativeRole(byName, "github.requested_reviewer", "user_id"),
                                nativeRole(byName, "github.reviewer_requester", "requested_by_id"),
                                IntegrationTable.internal("pull_request_id", "requested_at"))
                        .ownedBy(List.of("pull_request_id", "user_id"), List.of("pull_request_id")),
                IntegrationTable.child(
                                "github.requested_team",
                                nativeRole(byName, "github.team_requester", "requested_by_id"),
                                IntegrationTable.internal("pull_request_id", "requested_at", "team_id"))
                        .ownedBy(List.of("pull_request_id", "team_id"), List.of("pull_request_id")),
                IntegrationTable.child(
                                "github.pull_request_assignee",
                                nativeRole(byName, "github.pull_request_assignee", "user_id"),
                                IntegrationTable.internal("pull_request_id"))
                        .ownedBy(List.of("pull_request_id", "user_id"), List.of("pull_request_id")),
                // Names and descriptions define shared labels. No author is recorded.
                IntegrationTable.child(
                                "github.label",
                                IntegrationTable.internal(
                                        "id",
                                        "color",
                                        "description",
                                        "name",
                                        "repository_id",
                                        "last_sync_at",
                                        "created_at",
                                        "updated_at",
                                        "native_id",
                                        "server_id"))
                        .ownedBy(List.of("id"), List.of("repository_id")),
                // The login, name and avatar identify the organization. Its people are in organization_member.
                IntegrationTable.child(
                                "github.organization",
                                IntegrationTable.internal(
                                        "id",
                                        "created_at",
                                        "updated_at",
                                        "avatar_url",
                                        "native_id",
                                        "html_url",
                                        "login",
                                        "name",
                                        "last_sync_at",
                                        "server_id"))
                        .ownedBy(List.of("id"), List.of("server_id")),
                IntegrationTable.child(
                                "github.organization_member",
                                nativeRole(byName, "github.organization_member", "user_id"),
                                IntegrationTable.internal("organization_id", "role"))
                        .ownedBy(List.of("organization_id", "user_id"), List.of("organization_id")),
                IntegrationTable.child(
                                "github.commit",
                                IntegrationTable.internal("commit_id", "repository_id", "metadata_state"))
                        .ownedBy(List.of("commit_id"), List.of("repository_id")),
                // Only the change and commit keys are stored. Commit authors are handled on the commit.
                IntegrationTable.child(
                                "github.pull_request_commit", IntegrationTable.internal("commit_id", "pull_request_id"))
                        .ownedBy(List.of("commit_id", "pull_request_id"), List.of("pull_request_id", "commit_id")),
                // Only the change and label keys are stored.
                IntegrationTable.child(
                                "github.pull_request_label", IntegrationTable.internal("pull_request_id", "label_id"))
                        .ownedBy(List.of("pull_request_id", "label_id"), List.of("pull_request_id", "label_id")),
                // The checks belong to the author of the pull request.
                IntegrationTable.child(
                                "github.status_check_rollup_context",
                                nativeRole(
                                        byName,
                                        "github.status_check_rollup_context",
                                        "name",
                                        "app_name",
                                        "details_url",
                                        "context",
                                        "target_url"),
                                IntegrationTable.internal(
                                        "pull_request_id",
                                        "position",
                                        "kind",
                                        "node_id",
                                        "status",
                                        "conclusion",
                                        "app_id",
                                        "started_at",
                                        "completed_at",
                                        "state",
                                        "created_at"))
                        .ownedBy(List.of("pull_request_id", "position"), List.of("pull_request_id")),
                IntegrationTable.child(
                                "github.repository_access",
                                IntegrationTable.custom(
                                        "The provider keys are rechecked against the frozen identities.",
                                        List.of(new RepositoryAccessPersonDataStore(jdbc, mapper)),
                                        "reader_native_id"),
                                IntegrationTable.internal("connected_repository_id", "server_id", "workspace_id", "id"))
                        .ownedBy(List.of("id"), List.of("workspace_id", "connected_repository_id")),
                IntegrationTable.child(
                                "github.repository_collaborator",
                                nativeRole(byName, "github.repository_collaborator", "user_id"),
                                IntegrationTable.internal("permission", "repository_id"))
                        .ownedBy(List.of("repository_id", "user_id"), List.of("repository_id")),
                IntegrationTable.child(
                                "github.review_thread",
                                nativeRole(byName, "github.review_thread", "resolved_by_id"),
                                IntegrationTable.internal(
                                        "commit_sha",
                                        "created_at",
                                        "id",
                                        "line",
                                        "native_id",
                                        "node_id",
                                        "outdated",
                                        "path",
                                        "server_id",
                                        "pull_request_id",
                                        "resolution_changed_at",
                                        "resolved_at",
                                        "root_comment_id",
                                        "side",
                                        "start_line",
                                        "start_side",
                                        "state",
                                        "updated_at"))
                        .ownedBy(List.of("id"), List.of("pull_request_id")),
                // The slug and description belong to a team. Its people are in team_member.
                IntegrationTable.child(
                                "github.team",
                                IntegrationTable.internal(
                                        "id",
                                        "name",
                                        "created_at",
                                        "description",
                                        "html_url",
                                        "last_sync_at",
                                        "parent_id",
                                        "privacy",
                                        "updated_at",
                                        "native_id",
                                        "server_id",
                                        "slug",
                                        "organization_id",
                                        "organization_missing_since"))
                        .ownedBy(List.of("id"), List.of("organization_id")),
                IntegrationTable.child(
                                "github.team_member",
                                nativeRole(byName, "github.team_member", "user_id"),
                                IntegrationTable.internal("role", "team_id"))
                        .ownedBy(List.of("team_id", "user_id"), List.of("team_id")),
                // The permission belongs to the team as a whole.
                IntegrationTable.child(
                                "github.team_repository",
                                IntegrationTable.internal("permission", "repository_id", "team_id"))
                        .ownedBy(List.of("repository_id", "team_id"), List.of("team_id", "repository_id")),
                // One provider cursor records how far delivery recovery has read.
                IntegrationTable.child(
                                "github.webhook_redelivery_position", IntegrationTable.internal("id", "read_from"))
                        .ownedBy(List.of("id"), List.of("id")),
                // The connection selects an organization.
                IntegrationTable.connection(
                                "github.workspace_organization",
                                IntegrationTable.internal("organization_id", "workspace_id", "connection_id"))
                        .ownedBy(List.of("workspace_id", "connection_id"), List.of("workspace_id", "connection_id")),
                // A workspace can hide a team independently of its members.
                IntegrationTable.child(
                                "github.workspace_team", IntegrationTable.internal("workspace_id", "team_id", "hidden"))
                        .ownedBy(List.of("team_id", "workspace_id"), List.of("workspace_id", "team_id")));
    }

    @Override
    public List<PersonDataContributor> stores() {
        return List.copyOf(rows);
    }

    @Override
    @WorkspaceAgnostic("The sweep of erased people looks for their rows in every workspace")
    public Set<Long> named(Collection<Long> userIds) {
        return Set.copyOf(jdbc.getJdbcOperations()
                .query("""
                SELECT u.id FROM provider_user u WHERE u.id=ANY(?) AND EXISTS (
                    SELECT 1 FROM github.organization_member m WHERE m.user_id = u.id
                    UNION ALL SELECT 1 FROM github.team_member m WHERE m.user_id = u.id
                    UNION ALL SELECT 1 FROM github.repository_collaborator m WHERE m.user_id = u.id
                    UNION ALL SELECT 1 FROM github.issue_assignee m WHERE m.user_id = u.id
                    UNION ALL SELECT 1 FROM github.pull_request_assignee m WHERE m.user_id = u.id
                    UNION ALL SELECT 1 FROM github.requested_reviewer m WHERE m.user_id = u.id
                    UNION ALL SELECT 1 FROM github.requested_reviewer m WHERE m.requested_by_id = u.id
                    UNION ALL SELECT 1 FROM github.requested_team m WHERE m.requested_by_id = u.id
                    UNION ALL SELECT 1 FROM github.issue m WHERE m.closed_by_id = u.id
                    UNION ALL SELECT 1 FROM github.pull_request m WHERE m.closed_by_id = u.id
                    UNION ALL SELECT 1 FROM github.pull_request m WHERE m.merged_by_id = u.id
                    UNION ALL SELECT 1 FROM github.review_thread m WHERE m.resolved_by_id = u.id
                    UNION ALL SELECT 1 FROM github.comment m WHERE m.author_id = u.id
                    UNION ALL SELECT 1 FROM github.review m WHERE m.author_id = u.id
                    UNION ALL SELECT 1 FROM github.review_comment m WHERE m.author_id = u.id
                    UNION ALL SELECT 1 FROM github.milestone m WHERE m.creator_id = u.id
                    UNION ALL SELECT 1 FROM github.issue m WHERE m.author_id = u.id
                    UNION ALL SELECT 1 FROM github.pull_request m WHERE m.author_id = u.id
                )
                """, (rs, row) -> rs.getLong(1), new SqlArrayValue("bigint", userIds.toArray())));
    }

    private PersonDataCatalog.Store store(
            String name, String table, String person, String columns, String keys, String redaction, boolean text) {
        return new StillMatchingJdbcPersonDataStore(
                jdbc,
                mapper,
                name,
                "github." + table,
                "t." + person + " = ANY(:users)",
                columns,
                keys,
                redaction,
                text);
    }
}
