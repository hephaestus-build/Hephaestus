package de.tum.cit.aet.hephaestus.work.integrations.gitlab.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.StillMatchingJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.ToolPersonRows;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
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
@PersonDataStores({
    "gitlab.group_member",
    "gitlab.project_member",
    "gitlab.issue_assignee",
    "gitlab.merge_request_assignee",
    "gitlab.reviewer",
    "gitlab.approval",
    "gitlab.reviewer_requester",
    "gitlab.issue_closer",
    "gitlab.merge_request_closer",
    "gitlab.merge_request_merger",
    "gitlab.discussion",
    "gitlab.note",
    "gitlab.milestone",
    "gitlab.issue",
    "gitlab.merge_request",
    "gitlab.project_access"
})
class GitLabPersonData implements PersonDataCatalog.WorkStores, ToolPersonRows {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final List<PersonDataContributor> rows;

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
                        "id,native_id,provider_id,project_id,closed_by_id,closed_at",
                        "id",
                        "closed_by_id=NULL",
                        false),
                store(
                        "gitlab.merge_request_closer",
                        "merge_request",
                        "closed_by_id",
                        "id,native_id,provider_id,project_id,closed_by_id,closed_at",
                        "id",
                        "closed_by_id=NULL",
                        false),
                store(
                        "gitlab.merge_request_merger",
                        "merge_request",
                        "merge_user_id",
                        "id,native_id,provider_id,project_id,merge_user_id,merged_at",
                        "id",
                        "merge_user_id=NULL",
                        false),
                store(
                        "gitlab.discussion",
                        "discussion",
                        "resolved_by_id",
                        "id,provider_id,native_id,merge_request_id,issue_id,resolved,resolved_by_id,resolved_at,resolution_changed_at,created_at,updated_at",
                        "id",
                        "resolved_by_id=NULL",
                        false),
                store(
                        "gitlab.note",
                        "note",
                        "author_id",
                        "id,provider_id,native_id,merge_request_id,issue_id,discussion_id,author_id,body,web_url,commit_sha,old_path,new_path,old_line,new_line,line_range,created_at,updated_at",
                        "id",
                        "author_id=NULL,body=NULL,authored_text_erased=TRUE",
                        true),
                store(
                        "gitlab.milestone",
                        "milestone",
                        "creator_id",
                        "id,provider_id,native_id,project_id,group_id,iid,title,description,state,due_on,web_url,creator_id,created_at,updated_at,last_sync_at",
                        "id",
                        "creator_id=NULL,title='Erased work',description=NULL,web_url=NULL,authored_text_erased=TRUE",
                        true),
                store(
                        "gitlab.issue",
                        "issue",
                        "author_id",
                        "id,provider_id,native_id,project_id,iid,type,title,description,web_url,state,confidential,author_id,parent_issue_id,milestone_id,user_notes_count,child_items_total,child_items_closed,created_at,updated_at,closed_at,last_sync_at,deleted_at",
                        "id",
                        "author_id=NULL,title='Erased work',description=NULL,web_url=NULL,authored_text_erased=TRUE",
                        true),
                store(
                        "gitlab.merge_request",
                        "merge_request",
                        "author_id",
                        "id,provider_id,native_id,project_id,iid,title,description,web_url,state,draft,approved,detailed_merge_status,changes_requested,source_branch,target_branch,head_sha,base_sha,start_sha,merge_commit_sha,author_id,milestone_id,additions,deletions,changed_files,commits,user_notes_count,head_pipeline_sha,head_pipeline_status,head_pipeline,created_at,updated_at,merged_at,closed_at,last_sync_at,deleted_at",
                        "id",
                        "author_id=NULL,title='Erased work',description=NULL,web_url=NULL,head_pipeline=NULL,authored_text_erased=TRUE",
                        true));
    }

    @Override
    public List<PersonDataContributor> contributors() {
        return Stream.concat(rows.stream(), Stream.of(new ProjectAccessPersonDataStore(jdbc, mapper)))
                .toList();
    }

    @Override
    public List<PersonDataContributor> stores() {
        return rows;
    }

    @Override
    public Set<Long> named(Collection<Long> userIds) {
        return Set.copyOf(jdbc.getJdbcOperations()
                .query("""
                SELECT u.id FROM unnest(CAST(? AS bigint[])) AS u(id)
                WHERE EXISTS (SELECT 1 FROM gitlab.group_member m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM gitlab.project_member m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM gitlab.issue_assignee m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM gitlab.merge_request_assignee m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM gitlab.reviewer m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM gitlab.approval m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM gitlab.reviewer m WHERE m.requested_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM gitlab.issue m WHERE m.closed_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM gitlab.merge_request m WHERE m.closed_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM gitlab.merge_request m WHERE m.merge_user_id = u.id)
                    OR EXISTS (SELECT 1 FROM gitlab.discussion m WHERE m.resolved_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM gitlab.note m WHERE m.author_id = u.id)
                    OR EXISTS (SELECT 1 FROM gitlab.milestone m WHERE m.creator_id = u.id)
                    OR EXISTS (SELECT 1 FROM gitlab.issue m WHERE m.author_id = u.id)
                    OR EXISTS (SELECT 1 FROM gitlab.merge_request m WHERE m.author_id = u.id)
                """, (rs, row) -> rs.getLong(1), new SqlArrayValue("bigint", userIds.toArray())));
    }

    private PersonDataContributor store(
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
