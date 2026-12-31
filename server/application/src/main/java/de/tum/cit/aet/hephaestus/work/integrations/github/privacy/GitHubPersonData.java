package de.tum.cit.aet.hephaestus.work.integrations.github.privacy;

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
 * What GitHub's own tables hold about a person. The text stores mark each row that they redact. The mark never clears,
 * and the database gives a marked row the same redaction on every later write.
 */
@Component
@ConditionalOnServerRole
@PersonDataStores({
    "github.organization_member",
    "github.team_member",
    "github.repository_collaborator",
    "github.issue_assignee",
    "github.pull_request_assignee",
    "github.requested_reviewer",
    "github.reviewer_requester",
    "github.team_requester",
    "github.issue_closer",
    "github.pull_request_closer",
    "github.pull_request_merger",
    "github.review_thread",
    "github.comment",
    "github.review",
    "github.review_comment",
    "github.milestone",
    "github.issue",
    "github.pull_request",
    "github.repository_access"
})
class GitHubPersonData implements PersonDataCatalog.WorkStores, ToolPersonRows {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final List<PersonDataContributor> rows;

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
                        "id,native_id,provider_id,repository_id,closed_by_id,closed_at",
                        "id",
                        "closed_by_id=NULL",
                        false),
                store(
                        "github.pull_request_closer",
                        "pull_request",
                        "closed_by_id",
                        "id,native_id,provider_id,repository_id,closed_by_id,closed_at",
                        "id",
                        "closed_by_id=NULL",
                        false),
                store(
                        "github.pull_request_merger",
                        "pull_request",
                        "merged_by_id",
                        "id,native_id,provider_id,repository_id,merged_by_id,merged_at",
                        "id",
                        "merged_by_id=NULL",
                        false),
                store(
                        "github.review_thread",
                        "review_thread",
                        "resolved_by_id",
                        "id,created_at,updated_at,state,pull_request_id,root_comment_id,node_id,path,line,start_line,side,start_side,outdated,resolved_by_id,native_id,provider_id,commit_sha,resolved_at,resolution_changed_at",
                        "id",
                        "resolved_by_id=NULL",
                        false),
                store(
                        "github.comment",
                        "comment",
                        "author_id",
                        "id,created_at,updated_at,html_url,author_id,issue_id,pull_request_id,body,native_id,provider_id",
                        "id",
                        "author_id=NULL,body=NULL,authored_text_erased=TRUE",
                        true),
                store(
                        "github.review",
                        "review",
                        "author_id",
                        "id,commit_id,html_url,is_dismissed,state,submitted_at,author_id,pull_request_id,body,created_at,updated_at,native_id,provider_id",
                        "id",
                        "author_id=NULL,body=NULL,authored_text_erased=TRUE",
                        true),
                // diff_hunk stays: it is the repository code that the comment points at, not the commenter's words.
                store(
                        "github.review_comment",
                        "review_comment",
                        "author_id",
                        "id,created_at,updated_at,commit_id,html_url,line,original_commit_id,original_line,original_start_line,path,start_line,author_id,pull_request_id,review_id,thread_id,in_reply_to_id,body,diff_hunk,outdated,native_id,provider_id,side,start_side",
                        "id",
                        "author_id=NULL,body=NULL,authored_text_erased=TRUE",
                        true),
                store(
                        "github.milestone",
                        "milestone",
                        "creator_id",
                        "id,created_at,updated_at,closed_at,due_on,html_url,number,state,title,creator_id,repository_id,description,last_sync_at,native_id,provider_id",
                        "id",
                        "creator_id=NULL,title='Erased work',description=NULL,html_url=NULL,authored_text_erased=TRUE",
                        true),
                store(
                        "github.issue",
                        "issue",
                        "author_id",
                        "id,provider_id,native_id,repository_id,number,title,body,html_url,state,state_reason,is_locked,author_id,milestone_id,comments_count,parent_issue_id,sub_issues_total,sub_issues_completed,issue_type_id,created_at,updated_at,closed_at,last_sync_at,discussions_observed_at,deleted_at",
                        "id",
                        "author_id=NULL,title='Erased work',body=NULL,html_url=NULL,authored_text_erased=TRUE",
                        true),
                store(
                        "github.pull_request",
                        "pull_request",
                        "author_id",
                        "id,provider_id,native_id,repository_id,number,title,body,html_url,state,is_locked,author_id,merged_by_id,milestone_id,comments_count,draft,merged,merge_commit_sha,head_ref_name,head_sha,base_ref_name,base_sha,additions,deletions,changed_files,commits,merge_state_status,mergeable,review_decision,checks_sha,checks_state,checks_observed_at,reviewers_observed_at,discussions_observed_at,commits_read_head,commits_unlisted_head,created_at,updated_at,closed_at,merged_at,read_whole_at,last_sync_at,deleted_at",
                        "id",
                        "author_id=NULL,title='Erased work',body=NULL,html_url=NULL,authored_text_erased=TRUE",
                        true));
    }

    @Override
    public List<PersonDataContributor> contributors() {
        return Stream.concat(rows.stream(), Stream.of(new RepositoryAccessPersonDataStore(jdbc, mapper)))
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
                WHERE EXISTS (SELECT 1 FROM github.organization_member m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.team_member m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.repository_collaborator m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.issue_assignee m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.pull_request_assignee m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.requested_reviewer m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.requested_reviewer m WHERE m.requested_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.requested_team m WHERE m.requested_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.issue m WHERE m.closed_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.pull_request m WHERE m.closed_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.pull_request m WHERE m.merged_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.review_thread m WHERE m.resolved_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.comment m WHERE m.author_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.review m WHERE m.author_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.review_comment m WHERE m.author_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.milestone m WHERE m.creator_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.issue m WHERE m.author_id = u.id)
                    OR EXISTS (SELECT 1 FROM github.pull_request m WHERE m.author_id = u.id)
                """, (rs, row) -> rs.getLong(1), new SqlArrayValue("bigint", userIds.toArray())));
    }

    private PersonDataContributor store(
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
