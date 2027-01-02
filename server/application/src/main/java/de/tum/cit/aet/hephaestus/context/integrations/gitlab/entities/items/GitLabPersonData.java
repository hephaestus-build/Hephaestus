package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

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
 * What GitLab's own tables hold about a person. The text stores mark each row that they redact. The mark never clears,
 * and the database gives a marked row the same redaction on every later write.
 */
@Component
@ConditionalOnServerRole
class GitLabPersonData implements IntegrationTables, ToolPersonRows {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final List<PersonDataCatalog.Store> rows;

    GitLabPersonData(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.rows = List.of(
                store(
                        "gitlab.group_member",
                        "group_member",
                        "user_id",
                        "group_id,user_id,origin,access_level,from_group_native_id,expires_at",
                        "group_id,user_id,origin",
                        "",
                        false),
                store(
                        "gitlab.project_member",
                        "project_member",
                        "user_id",
                        "project_id,user_id,origin,access_level,from_group_native_id,expires_at",
                        "project_id,user_id,origin",
                        "",
                        false),
                store(
                        "gitlab.issue_assignee",
                        "issue_assignee",
                        "user_id",
                        "issue_id,user_id",
                        "issue_id,user_id",
                        "",
                        false),
                store(
                        "gitlab.merge_request_assignee",
                        "merge_request_assignee",
                        "user_id",
                        "merge_request_id,user_id",
                        "merge_request_id,user_id",
                        "",
                        false),
                store(
                        "gitlab.reviewer",
                        "reviewer",
                        "user_id",
                        "merge_request_id,user_id,state,state_changed_at,requested_at,requested_by_id",
                        "merge_request_id,user_id",
                        "",
                        false),
                store(
                        "gitlab.approval",
                        "approval",
                        "user_id",
                        "id,merge_request_id,user_id,approved_at,withdrawn_at",
                        "id",
                        "",
                        false),
                store(
                        "gitlab.reviewer_requester",
                        "reviewer",
                        "requested_by_id",
                        "merge_request_id,user_id,requested_by_id,requested_at",
                        "merge_request_id,user_id",
                        "requested_by_id=NULL",
                        false),
                store(
                        "gitlab.issue_closer",
                        "issue",
                        "closed_by_id",
                        "id,native_id,server_id,project_id,closed_by_id,closed_at",
                        "id",
                        "closed_by_id=NULL",
                        false),
                store(
                        "gitlab.merge_request_closer",
                        "merge_request",
                        "closed_by_id",
                        "id,native_id,server_id,project_id,closed_by_id,closed_at",
                        "id",
                        "closed_by_id=NULL",
                        false),
                store(
                        "gitlab.merge_request_merger",
                        "merge_request",
                        "merge_user_id",
                        "id,native_id,server_id,project_id,merge_user_id,merged_at",
                        "id",
                        "merge_user_id=NULL",
                        false),
                store(
                        "gitlab.discussion",
                        "discussion",
                        "resolved_by_id",
                        "id,server_id,native_id,merge_request_id,issue_id,resolved,resolved_by_id,resolved_at,resolution_changed_at,created_at,updated_at",
                        "id",
                        "resolved_by_id=NULL",
                        false),
                store(
                        "gitlab.note",
                        "note",
                        "author_id",
                        "id,server_id,native_id,merge_request_id,issue_id,discussion_id,author_id,body,web_url,commit_sha,old_path,new_path,old_line,new_line,start_old_line,start_new_line,created_at,updated_at",
                        "id",
                        "author_id=NULL,body=NULL,authored_text_erased=TRUE",
                        true),
                store(
                        "gitlab.milestone",
                        "milestone",
                        "creator_id",
                        "id,server_id,native_id,project_id,group_id,iid,title,description,state,due_on,web_url,creator_id,created_at,updated_at,last_sync_at",
                        "id",
                        "creator_id=NULL,title='Erased work',description=NULL,web_url=NULL,authored_text_erased=TRUE",
                        true),
                store(
                        "gitlab.issue",
                        "issue",
                        "author_id",
                        "id,server_id,native_id,project_id,iid,type,title,description,web_url,state,confidential,author_id,milestone_id,user_notes_count,child_items_total,child_items_closed,created_at,updated_at,closed_at,last_sync_at,deleted_at",
                        "id",
                        "author_id=NULL,title='Erased work',description=NULL,web_url=NULL,authored_text_erased=TRUE",
                        true),
                ofAuthor(
                        "gitlab.pipeline_job",
                        "merge_request_id,position,native_id,name,stage,status,started_at,finished_at"),
                ofAuthor(
                        "gitlab.pipeline_test_suite",
                        "merge_request_id,position,name,total,passed,failed,skipped,errors"),
                store(
                        "gitlab.merge_request",
                        "merge_request",
                        "author_id",
                        "id,server_id,native_id,project_id,iid,title,description,web_url,state,draft,approved,detailed_merge_status,changes_requested,source_branch,target_branch,head_sha,base_sha,start_sha,merge_commit_sha,author_id,milestone_id,additions,deletions,changed_files,commits,user_notes_count,head_pipeline_sha,head_pipeline_status,head_pipeline_path,head_pipeline_complete,tests_total,tests_passed,tests_failed,tests_skipped,tests_errors,tests_partial,created_at,updated_at,merged_at,closed_at,last_sync_at,deleted_at",
                        "id",
                        "author_id=NULL,title='Erased work',description=NULL,web_url=NULL,source_branch=NULL,head_pipeline_path=NULL,head_pipeline_complete=NULL,tests_total=NULL,tests_passed=NULL,tests_failed=NULL,tests_skipped=NULL,tests_errors=NULL,tests_partial=NULL,authored_text_erased=TRUE",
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
                                "gitlab.approval",
                                nativeRole(byName, "gitlab.approval", "user_id"),
                                IntegrationTable.internal("approved_at", "id", "merge_request_id", "withdrawn_at"))
                        .ownedBy(List.of("id"), List.of("merge_request_id")),
                // The connection keeps sync cursors and access proof for the selected path.
                IntegrationTable.connection(
                        "gitlab.connected_project",
                        IntegrationTable.internal(
                                "id",
                                "labels_synced_at",
                                "milestones_synced_at",
                                "path_with_namespace",
                                "repository_synced_at",
                                "workspace_id",
                                "backfill_last_run_at",
                                "collaborators_synced_at",
                                "issue_sync_cursor",
                                "merge_request_sync_cursor",
                                "issue_backfill_high_water_mark",
                                "issue_backfill_checkpoint",
                                "merge_request_backfill_high_water_mark",
                                "merge_request_backfill_checkpoint",
                                "issues_synced_at",
                                "merge_requests_synced_at",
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
                                "merge_request_recent_cursor",
                                "merge_request_recent_window_start",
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
                                "gitlab.deleted_item", IntegrationTable.internal("project_id", "kind", "native_id"))
                        .ownedBy(List.of("project_id", "kind", "native_id"), List.of("project_id")),
                IntegrationTable.child(
                                "gitlab.discussion",
                                nativeRole(byName, "gitlab.discussion", "resolved_by_id"),
                                IntegrationTable.internal(
                                        "created_at",
                                        "id",
                                        "issue_id",
                                        "merge_request_id",
                                        "native_id",
                                        "server_id",
                                        "resolution_changed_at",
                                        "resolved",
                                        "resolved_at",
                                        "updated_at"))
                        .ownedBy(List.of("id"), List.of("issue_id", "merge_request_id")),
                // The name, path and avatar identify a group. Its people are in group_member.
                IntegrationTable.connection(
                        "gitlab.group",
                        IntegrationTable.internal(
                                "workspace_id",
                                "connection_id",
                                "id",
                                "server_id",
                                "native_id",
                                "parent_group_id",
                                "full_path",
                                "name",
                                "description",
                                "web_url",
                                "avatar_url",
                                "visibility",
                                "created_at",
                                "updated_at",
                                "last_sync_at")),
                IntegrationTable.child(
                                "gitlab.group_member",
                                nativeRole(byName, "gitlab.group_member", "user_id"),
                                IntegrationTable.internal(
                                        "access_level", "expires_at", "from_group_native_id", "group_id", "origin"))
                        .ownedBy(List.of("group_id", "user_id", "origin"), List.of("group_id")),
                IntegrationTable.item(
                                "gitlab.issue",
                                nativeRole(byName, "gitlab.issue_closer", "closed_by_id"),
                                nativeRole(byName, "gitlab.issue", "author_id", "title", "description", "web_url"),
                                IntegrationTable.internal(
                                        "authored_text_erased",
                                        "child_items_closed",
                                        "child_items_total",
                                        "closed_as_duplicate",
                                        "closed_at",
                                        "confidential",
                                        "created_at",
                                        "deleted_at",
                                        "discussions_observed_at",
                                        "discussions_read_whole",
                                        "discussions_unstored_notes",
                                        "id",
                                        "iid",
                                        "last_sync_at",
                                        "milestone_id",
                                        "native_id",
                                        "project_id",
                                        "server_id",
                                        "read_whole_at",
                                        "state",
                                        "state_observed_at",
                                        "type",
                                        "updated_at",
                                        "user_notes_count"))
                        .ownedBy(List.of("id"), List.of("project_id")),
                IntegrationTable.child(
                                "gitlab.issue_assignee",
                                nativeRole(byName, "gitlab.issue_assignee", "user_id"),
                                IntegrationTable.internal("issue_id"))
                        .ownedBy(List.of("issue_id", "user_id"), List.of("issue_id")),
                // Only the issue and label keys are stored.
                IntegrationTable.child("gitlab.issue_label", IntegrationTable.internal("issue_id", "label_id"))
                        .ownedBy(List.of("issue_id", "label_id"), List.of("issue_id", "label_id")),
                // The namespace, description and default branch belong to the project. Its members are separate.
                IntegrationTable.child(
                                "gitlab.project",
                                IntegrationTable.internal(
                                        "id",
                                        "server_id",
                                        "native_id",
                                        "group_id",
                                        "path_with_namespace",
                                        "name",
                                        "description",
                                        "web_url",
                                        "default_branch",
                                        "visibility",
                                        "archived",
                                        "issues_access",
                                        "merge_requests_access",
                                        "repository_access",
                                        "feature_access_read_at",
                                        "metadata_observed_at",
                                        "readers_listed_at",
                                        "readers_generation",
                                        "created_at",
                                        "updated_at",
                                        "last_sync_at"))
                        .ownedBy(List.of("id"), List.of("server_id"))
                        .selectedIn("gitlab.connected_project"),
                IntegrationTable.item(
                                "gitlab.merge_request",
                                nativeRole(byName, "gitlab.merge_request_closer", "closed_by_id"),
                                nativeRole(byName, "gitlab.merge_request_merger", "merge_user_id"),
                                nativeRole(
                                        byName,
                                        "gitlab.merge_request",
                                        "author_id",
                                        "title",
                                        "description",
                                        "web_url",
                                        "source_branch"),
                                IntegrationTable.internal(
                                        "additions",
                                        "approved",
                                        "authored_text_erased",
                                        "base_sha",
                                        "changed_files",
                                        "changes_requested",
                                        "closed_at",
                                        "closing_issues_listed",
                                        "closing_issues_read_for",
                                        "commits",
                                        "commits_read_head",
                                        "commits_unlisted_head",
                                        "created_at",
                                        "deleted_at",
                                        "deletions",
                                        "detailed_merge_status",
                                        "discussions_observed_at",
                                        "discussions_read_whole",
                                        "discussions_unstored_notes",
                                        "draft",
                                        "head_pipeline_observed_at",
                                        "head_pipeline_sha",
                                        "head_pipeline_status",
                                        "head_pipeline_path",
                                        "head_pipeline_complete",
                                        "tests_total",
                                        "tests_passed",
                                        "tests_failed",
                                        "tests_skipped",
                                        "tests_errors",
                                        "tests_partial",
                                        "head_sha",
                                        "id",
                                        "iid",
                                        "last_sync_at",
                                        "merge_commit_sha",
                                        "merged_at",
                                        "milestone_id",
                                        "native_id",
                                        "project_id",
                                        "server_id",
                                        "read_whole_at",
                                        "reviewers_observed_at",
                                        "reviews_read_whole",
                                        "start_sha",
                                        "state",
                                        "state_observed_at",
                                        "target_branch",
                                        "updated_at",
                                        "user_notes_count"))
                        .ownedBy(List.of("id"), List.of("project_id")),
                // The jobs and the test suites belong to the author of the merge request.
                IntegrationTable.child(
                                "gitlab.pipeline_job",
                                nativeRole(byName, "gitlab.pipeline_job", "name", "stage"),
                                IntegrationTable.internal(
                                        "merge_request_id",
                                        "position",
                                        "native_id",
                                        "status",
                                        "started_at",
                                        "finished_at"))
                        .ownedBy(List.of("merge_request_id", "position"), List.of("merge_request_id")),
                IntegrationTable.child(
                                "gitlab.pipeline_test_suite",
                                nativeRole(byName, "gitlab.pipeline_test_suite", "name"),
                                IntegrationTable.internal(
                                        "merge_request_id",
                                        "position",
                                        "total",
                                        "passed",
                                        "failed",
                                        "skipped",
                                        "errors"))
                        .ownedBy(List.of("merge_request_id", "position"), List.of("merge_request_id")),
                IntegrationTable.child(
                                "gitlab.note",
                                nativeRole(byName, "gitlab.note", "author_id", "body"),
                                IntegrationTable.internal(
                                        "authored_text_erased",
                                        "commit_sha",
                                        "created_at",
                                        "discussion_id",
                                        "id",
                                        "issue_id",
                                        "start_new_line",
                                        "start_old_line",
                                        "merge_request_id",
                                        "native_id",
                                        "new_line",
                                        "new_path",
                                        "old_line",
                                        "old_path",
                                        "server_id",
                                        "updated_at",
                                        "web_url"))
                        .ownedBy(List.of("id"), List.of("issue_id", "merge_request_id")),
                IntegrationTable.child(
                                "gitlab.reviewer",
                                nativeRole(byName, "gitlab.reviewer", "user_id"),
                                nativeRole(byName, "gitlab.reviewer_requester", "requested_by_id"),
                                IntegrationTable.internal(
                                        "merge_request_id", "requested_at", "state", "state_changed_at"))
                        .ownedBy(List.of("merge_request_id", "user_id"), List.of("merge_request_id")),
                IntegrationTable.child(
                                "gitlab.merge_request_assignee",
                                nativeRole(byName, "gitlab.merge_request_assignee", "user_id"),
                                IntegrationTable.internal("merge_request_id"))
                        .ownedBy(List.of("merge_request_id", "user_id"), List.of("merge_request_id")),
                // A retry records the item number and time of the attempt.
                IntegrationTable.child(
                                "gitlab.item_retry",
                                IntegrationTable.internal(
                                        "workspace_id", "connected_project_id", "kind", "iid", "last_attempt_at"))
                        .ownedBy(
                                List.of("connected_project_id", "kind", "iid"),
                                List.of("workspace_id", "connected_project_id")),
                // Names and descriptions define shared labels. No author is recorded.
                IntegrationTable.child(
                                "gitlab.label",
                                IntegrationTable.internal(
                                        "id",
                                        "server_id",
                                        "native_id",
                                        "project_id",
                                        "group_id",
                                        "name",
                                        "color",
                                        "description",
                                        "created_at",
                                        "updated_at",
                                        "last_sync_at"))
                        .ownedBy(List.of("id"), List.of("project_id", "group_id")),
                // Only the change and commit keys are stored. Commit authors are handled on the commit.
                IntegrationTable.child(
                                "gitlab.merge_request_commit",
                                IntegrationTable.internal("merge_request_id", "commit_id"))
                        .ownedBy(List.of("merge_request_id", "commit_id"), List.of("merge_request_id", "commit_id")),
                // Only the change and label keys are stored.
                IntegrationTable.child(
                                "gitlab.merge_request_label", IntegrationTable.internal("merge_request_id", "label_id"))
                        .ownedBy(List.of("merge_request_id", "label_id"), List.of("merge_request_id", "label_id")),
                IntegrationTable.child(
                                "gitlab.milestone",
                                nativeRole(byName, "gitlab.milestone", "creator_id", "title", "description", "web_url"),
                                IntegrationTable.internal(
                                        "authored_text_erased",
                                        "created_at",
                                        "due_on",
                                        "group_id",
                                        "id",
                                        "iid",
                                        "last_sync_at",
                                        "native_id",
                                        "project_id",
                                        "server_id",
                                        "state",
                                        "updated_at"))
                        .ownedBy(List.of("id"), List.of("project_id", "group_id")),
                IntegrationTable.child(
                                "gitlab.project_access",
                                IntegrationTable.custom(
                                        "The provider keys are rechecked against the frozen identities.",
                                        List.of(new ProjectAccessPersonDataStore(jdbc, mapper)),
                                        "reader_native_id"),
                                IntegrationTable.internal("connected_project_id", "server_id", "workspace_id"))
                        .ownedBy(
                                List.of("connected_project_id", "reader_native_id"),
                                List.of("workspace_id", "connected_project_id")),
                IntegrationTable.child(
                                "gitlab.project_member",
                                nativeRole(byName, "gitlab.project_member", "user_id"),
                                IntegrationTable.internal(
                                        "access_level", "expires_at", "from_group_native_id", "origin", "project_id"))
                        .ownedBy(List.of("project_id", "user_id", "origin"), List.of("project_id")),
                // The selection receipt is a UUID for the excluded path.
                IntegrationTable.connection(
                        "gitlab.stopped_project",
                        IntegrationTable.internal(
                                "workspace_id",
                                "server_id",
                                "native_id",
                                "receipt",
                                "id",
                                "connection_id",
                                "included")),
                // The connection selects a group.
                IntegrationTable.connection(
                                "gitlab.workspace_group",
                                IntegrationTable.internal("connection_id", "group_id", "workspace_id"))
                        .ownedBy(List.of("group_id"), List.of("workspace_id", "connection_id")),
                // A workspace can hide a group independently of its members.
                IntegrationTable.child(
                                "gitlab.workspace_group_settings",
                                IntegrationTable.internal("workspace_id", "group_id", "hidden"))
                        .ownedBy(List.of("workspace_id", "group_id"), List.of("workspace_id", "group_id")));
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
                    SELECT 1 FROM gitlab.group_member m WHERE m.user_id = u.id
                    UNION ALL SELECT 1 FROM gitlab.project_member m WHERE m.user_id = u.id
                    UNION ALL SELECT 1 FROM gitlab.issue_assignee m WHERE m.user_id = u.id
                    UNION ALL SELECT 1 FROM gitlab.merge_request_assignee m WHERE m.user_id = u.id
                    UNION ALL SELECT 1 FROM gitlab.reviewer m WHERE m.user_id = u.id
                    UNION ALL SELECT 1 FROM gitlab.approval m WHERE m.user_id = u.id
                    UNION ALL SELECT 1 FROM gitlab.reviewer m WHERE m.requested_by_id = u.id
                    UNION ALL SELECT 1 FROM gitlab.issue m WHERE m.closed_by_id = u.id
                    UNION ALL SELECT 1 FROM gitlab.merge_request m WHERE m.closed_by_id = u.id
                    UNION ALL SELECT 1 FROM gitlab.merge_request m WHERE m.merge_user_id = u.id
                    UNION ALL SELECT 1 FROM gitlab.discussion m WHERE m.resolved_by_id = u.id
                    UNION ALL SELECT 1 FROM gitlab.note m WHERE m.author_id = u.id
                    UNION ALL SELECT 1 FROM gitlab.milestone m WHERE m.creator_id = u.id
                    UNION ALL SELECT 1 FROM gitlab.issue m WHERE m.author_id = u.id
                    UNION ALL SELECT 1 FROM gitlab.merge_request m WHERE m.author_id = u.id
                )
                """, (rs, row) -> rs.getLong(1), new SqlArrayValue("bigint", userIds.toArray())));
    }

    /** The rows of a list that belong to the author of their merge request. */
    private PersonDataCatalog.Store ofAuthor(String table, String columns) {
        return new StillMatchingJdbcPersonDataStore(
                jdbc,
                mapper,
                table,
                table,
                "t.merge_request_id IN (SELECT m.id FROM gitlab.merge_request m WHERE m.author_id = ANY(:users))",
                columns,
                "merge_request_id,position",
                "");
    }

    private PersonDataCatalog.Store store(
            String name, String table, String person, String columns, String keys, String redaction, boolean text) {
        return new StillMatchingJdbcPersonDataStore(
                jdbc,
                mapper,
                name,
                "gitlab." + table,
                "t." + person + " = ANY(:users)",
                columns,
                keys,
                redaction,
                text);
    }
}
