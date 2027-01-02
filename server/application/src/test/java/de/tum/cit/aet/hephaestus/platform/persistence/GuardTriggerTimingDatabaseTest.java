package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.OwnSchemas;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A guard that only validates an UPDATE runs AFTER the row write. With any BEFORE UPDATE row trigger on a table, even
 * one limited to other columns, PostgreSQL locks the row FOR UPDATE whenever an UPDATE names a key column, changed or
 * not, and that lock blocks every foreign-key write that references the row until commit. A BEFORE UPDATE trigger stays
 * only where it changes the row or orders locks, or where the stronger lock blocks no write; each one names why.
 */
@Tag("database")
class GuardTriggerTimingDatabaseTest {
    private static final Map<String, String> BEFORE_UPDATE_TRIGGERS = Map.ofEntries(
            Map.entry(
                    "reviews.criterion_basis.criterion_basis_cleared",
                    "takes the quoted words away with their source by setting NEW.quote"),
            Map.entry(
                    "reviews.finding_basis.finding_basis_cleared",
                    "takes the quoted words away with their source by setting NEW.quote"),
            Map.entry(
                    "reviews.evidence.evidence_source",
                    "takes the quoted words away with their source by setting NEW.quote"),
            Map.entry(
                    "integration_app.app_server",
                    "derives NEW.native_app_type from the app or its server before the uniqueness check"),
            Map.entry(
                    "github.pull_request.trg_pull_request_keeps_details_erased",
                    "clears NEW.head_ref_name and the NEW.rollup columns when the author is erased"),
            Map.entry("account.account_authority", "raises the account generation by setting NEW.authority_generation"),
            Map.entry(
                    "workspace.workspace_status_narrows_authority",
                    "raises the workspace generation by setting NEW.authority_generation"),
            Map.entry(
                    "workspace.trg_reserve_workspace_slug",
                    "fires for a changed slug only, and a changed key column takes the stronger lock anyway"),
            Map.entry(
                    "connection.connection_counts_repository_access",
                    "counts a change of the access by setting NEW.repository_access_generation"),
            Map.entry("membership.membership_last_left", "keeps when the member last left by setting NEW.last_left_at"),
            Map.entry(
                    "llm_model.llm_model_own_call_pool",
                    "gives the model its own call pool by setting NEW.call_pool_id"),
            Map.entry(
                    "text_source.text_source_one_audience",
                    "copies the facts of the result by setting NEW.practice_id, NEW.review_id and NEW.review_audience"),
            Map.entry(
                    "workspace_llm_model.workspace_llm_model_own_call_pool",
                    "gives the model its own call pool by setting NEW.call_pool_id"),
            Map.entry("auth_event.trg_auth_event_block_mutation", "no foreign key references the table"),
            Map.entry(
                    "config_audit_event.trg_config_audit_event_block_mutation", "no foreign key references the table"),
            Map.entry(
                    "provider_user.trg_provider_user_keeps_erasure_tombstone",
                    "keeps an erased person's tombstone by setting NEW.login and clearing the profile"),
            Map.entry(
                    "item_event.trg_item_event_actor_skips_erased_user",
                    "clears an erased person by setting NEW.actor_user_id or NEW.on_behalf_of_user_id; no writer names an"
                            + " unchanged key column"),
            Map.entry(
                    "item_event_change.trg_item_event_change_skips_erased_user",
                    "clears an erased person by setting NEW.user_id"),
            Map.entry(
                    "learning_entry_version.learning_entry_version_published",
                    "clears NEW.part_type and NEW.part_key when the item is erased, because a part is words of the item"),
            Map.entry(
                    "plan_goal.keep_goal_without_outcome",
                    "keeps the chosen name as NEW.words and raises NEW.revision when the outcome goes"),
            Map.entry("git.commit.trg_keep_erased_text", "clears the message and keeps the mark on a commit"),
            Map.entry(
                    "git.commit_actor.trg_keep_erased_actor",
                    "keeps the previous actor when a replay tries to replace an erased one"),
            Map.entry(
                    "github.comment.trg_comment_keeps_authored_text_erased",
                    "rewrites NEW: keeps the mark and redacts a marked row or an erased author's text"),
            Map.entry(
                    "github.connected_repository.repository_proof_change_time",
                    "sets NEW.proof_changed_at without a second write that can lock the connection"),
            Map.entry(
                    "github.connected_repository.repository_proof_generation_changed",
                    "sets NEW.proof_generation_at without a second write that can lock the connection"),
            Map.entry(
                    "github.issue.trg_issue_closer_skips_erased_user",
                    "clears an erased closer by setting NEW.closed_by_id"),
            Map.entry(
                    "github.issue.trg_issue_keeps_authored_text_erased",
                    "rewrites NEW: keeps the mark and redacts a marked row or an erased author's text"),
            Map.entry(
                    "github.issue_assignee.trg_issue_assignee_skips_erased_user",
                    "skips an erased person's row by returning NULL"),
            Map.entry(
                    "github.milestone.trg_milestone_keeps_authored_text_erased",
                    "rewrites NEW: keeps the mark and redacts a marked row or an erased creator's text"),
            Map.entry(
                    "github.organization_member.trg_organization_member_skips_erased_user",
                    "skips an erased person's row by returning NULL"),
            Map.entry(
                    "github.pull_request.trg_pull_request_closer_skips_erased_user",
                    "clears an erased closer by setting NEW.closed_by_id"),
            Map.entry(
                    "github.pull_request.trg_pull_request_keeps_authored_text_erased",
                    "rewrites NEW: keeps the mark and redacts a marked row or an erased author's text"),
            Map.entry(
                    "github.pull_request.trg_pull_request_merger_skips_erased_user",
                    "clears an erased merger by setting NEW.merged_by_id"),
            Map.entry(
                    "github.pull_request_assignee.trg_pull_request_assignee_skips_erased_user",
                    "skips an erased person's row by returning NULL"),
            Map.entry(
                    "github.repository_collaborator.trg_repository_collaborator_skips_erased_user",
                    "skips an erased person's row by returning NULL"),
            Map.entry(
                    "github.requested_reviewer.trg_requested_reviewer_requester_skips_erased_user",
                    "clears an erased requester by setting NEW.requested_by_id"),
            Map.entry(
                    "github.requested_reviewer.trg_requested_reviewer_skips_erased_user",
                    "skips an erased person's row by returning NULL"),
            Map.entry(
                    "github.requested_team.trg_requested_team_requester_skips_erased_user",
                    "clears an erased requester by setting NEW.requested_by_id"),
            Map.entry(
                    "github.review.trg_review_keeps_authored_text_erased",
                    "rewrites NEW: keeps the mark and redacts a marked row or an erased author's text"),
            Map.entry(
                    "github.review_comment.trg_review_comment_keeps_authored_text_erased",
                    "rewrites NEW: keeps the mark and redacts a marked row or an erased author's text"),
            Map.entry(
                    "github.review_thread.trg_review_thread_resolver_skips_erased_user",
                    "clears an erased resolver by setting NEW.resolved_by_id"),
            Map.entry(
                    "github.team_member.trg_team_member_skips_erased_user",
                    "skips an erased person's row by returning NULL"),
            Map.entry(
                    "gitlab.approval.trg_approval_skips_erased_user", "skips an erased person's row by returning NULL"),
            Map.entry(
                    "gitlab.connected_project.project_proof_change_time",
                    "sets NEW.proof_changed_at without a second write that can lock the connection"),
            Map.entry(
                    "gitlab.connected_project.project_proof_generation_changed",
                    "sets NEW.proof_generation_at without a second write that can lock the connection"),
            Map.entry(
                    "gitlab.discussion.trg_discussion_resolver_skips_erased_user",
                    "clears an erased resolver by setting NEW.resolved_by_id"),
            Map.entry(
                    "gitlab.group_member.trg_group_member_skips_erased_user",
                    "skips an erased person's row by returning NULL"),
            Map.entry(
                    "gitlab.issue.trg_issue_closer_skips_erased_user",
                    "clears an erased closer by setting NEW.closed_by_id"),
            Map.entry(
                    "gitlab.issue.trg_issue_keeps_authored_text_erased",
                    "rewrites NEW: keeps the mark and redacts a marked row or an erased author's text"),
            Map.entry(
                    "gitlab.issue_assignee.trg_issue_assignee_skips_erased_user",
                    "skips an erased person's row by returning NULL"),
            Map.entry(
                    "gitlab.merge_request.trg_merge_request_closer_skips_erased_user",
                    "clears an erased closer by setting NEW.closed_by_id"),
            Map.entry(
                    "gitlab.merge_request.trg_merge_request_keeps_authored_text_erased",
                    "rewrites NEW: keeps the mark and redacts a marked row or an erased author's text"),
            Map.entry(
                    "gitlab.merge_request.trg_merge_request_keeps_pipeline_erased",
                    "rewrites NEW: clears the pipeline details of a marked row"),
            Map.entry(
                    "gitlab.merge_request.trg_merge_request_merge_user_skips_erased_user",
                    "clears an erased merger by setting NEW.merge_user_id"),
            Map.entry(
                    "gitlab.merge_request_assignee.trg_merge_request_assignee_skips_erased_user",
                    "skips an erased person's row by returning NULL"),
            Map.entry(
                    "gitlab.milestone.trg_milestone_keeps_authored_text_erased",
                    "rewrites NEW: keeps the mark and redacts a marked row or an erased creator's text"),
            Map.entry(
                    "gitlab.note.trg_note_keeps_authored_text_erased",
                    "rewrites NEW: keeps the mark and redacts a marked row or an erased author's text"),
            Map.entry(
                    "gitlab.project_member.trg_project_member_skips_erased_user",
                    "skips an erased person's row by returning NULL"),
            Map.entry(
                    "gitlab.reviewer.trg_reviewer_requester_skips_erased_user",
                    "clears an erased requester by setting NEW.requested_by_id"),
            Map.entry(
                    "gitlab.reviewer.trg_reviewer_skips_erased_user",
                    "skips an erased person's row by returning NULL"));

    /** BEFORE (2) ROW (1) triggers that fire on UPDATE (16), on parent tables; a partition repeats its parent's. */
    private static final String BEFORE_UPDATE_ROW_TRIGGERS = """
            SELECT""" + OwnSchemas.name("c") + """
            || '.' || t.tgname FROM pg_trigger t JOIN pg_class c ON c.oid = t.tgrelid
            WHERE NOT t.tgisinternal AND t.tgparentid = 0 AND c.relnamespace IN""" + OwnSchemas.OIDS + """
              AND (t.tgtype & 1) = 1 AND (t.tgtype & 2) = 2 AND (t.tgtype & 16) = 16
            ORDER BY 1
            """;

    @Test
    void shouldRunEveryGuardThatOnlyValidatesAnUpdateAfterTheRowWrite() throws Exception {
        var database = PracticeDatabase.withHistory("prod");

        assertThat(PracticeDatabase.column(database, BEFORE_UPDATE_ROW_TRIGGERS))
                .as("BEFORE UPDATE row triggers; a guard that only validates belongs AFTER the write")
                .containsExactlyInAnyOrderElementsOf(BEFORE_UPDATE_TRIGGERS.keySet());
    }

    @Test
    void shouldEndAReaderListingWithoutWaitingForTheConnectionLock() throws Exception {
        var database = PracticeDatabase.withHistory("prod");
        PracticeDatabase.execute(database, """
                INSERT INTO workspace(organization_id,id,slug,display_name,account_login,account_type,status)
                    VALUES (978000,997114,'proof-times','Proof times','proof-times','ORG','ACTIVE');
                INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,server_url,origin,
                                       github_installation_id,config)
                    VALUES (997114,997114,'GITHUB','997114','ACTIVE','https://github.com','https://github.com',
                            997114,'{"mode":"GITHUB_APP"}');
                INSERT INTO github.connected_repository(id,workspace_id,connection_id,server_id,generated_paths,
                        name_with_owner,native_id,visibility_class,proof_state,proof_reason,proof_connection_id,
                        proof_access_generation,proof_generation_at,proof_changed_at)
                    SELECT 997114,997114,997114,id,'{}','course/proof-times',997114,'RESTRICTED','PROVEN',
                           'READERS_LISTED',997114,1,'2000-01-01','2000-01-01'
                    FROM integration_server WHERE type='GITHUB' AND server_url='https://github.com';
                INSERT INTO github.repository_access(workspace_id,connected_repository_id,server_id,reader_native_id)
                    SELECT workspace_id,id,server_id,11 FROM github.connected_repository WHERE id=997114;
                """);

        try (var suspension = connect(database);
                var removal = connect(database);
                var lock = suspension.createStatement();
                var end = removal.createStatement()) {
            suspension.setAutoCommit(false);
            try {
                try (var held = lock.executeQuery("SELECT id FROM connection WHERE id=997114 FOR UPDATE")) {
                    assertThat(held.next()).isTrue();
                }
                end.execute("SET lock_timeout = '2s'");
                try (var ended = end.executeQuery("""
                        SELECT github.end_repository_listings(server_id, native_id)
                        FROM github.connected_repository WHERE id=997114
                        """)) {
                    assertThat(ended.next()).isTrue();
                    assertThat(ended.getInt(1)).isOne();
                }
            } finally {
                suspension.rollback();
            }
        }

        assertThat(PracticeDatabase.column(database, """
                SELECT proof_generation::text FROM github.connected_repository
                WHERE id=997114 AND proof_generation_at > '2000-01-01' AND proof_changed_at > '2000-01-01'
                  AND NOT EXISTS (SELECT FROM github.repository_access WHERE connected_repository_id=997114)
                """)).containsExactly("1");
    }

    /** The reason for the rule: the foreign-key check of a referencing write takes FOR KEY SHARE on the row. */
    @Test
    void shouldLetAForeignKeyCheckPassAnUpdateThatNamesTheKeyOnlyWithoutABeforeUpdateTrigger() throws Exception {
        var database = freshDatabase();
        PracticeDatabase.execute(database, """
                CREATE TABLE parent (id int PRIMARY KEY, note text, slug text);
                INSERT INTO parent VALUES (1, 'a');
                CREATE FUNCTION pass() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RETURN NEW; END $$;
                CREATE TRIGGER guard AFTER UPDATE ON parent FOR EACH ROW EXECUTE FUNCTION pass();
                """);
        assertThat(keyShareWhileTheKeyIsNamed(database)).isTrue();

        PracticeDatabase.execute(database, """
                DROP TRIGGER guard ON parent;
                CREATE TRIGGER guard BEFORE UPDATE OF slug ON parent FOR EACH ROW EXECUTE FUNCTION pass();
                """);
        assertThat(keyShareWhileTheKeyIsNamed(database)).isFalse();
    }

    private static boolean keyShareWhileTheKeyIsNamed(TestDatabase database) throws SQLException {
        try (var writer = connect(database);
                var reader = connect(database)) {
            writer.setAutoCommit(false);
            reader.setAutoCommit(false);
            try (var update = writer.createStatement();
                    var keyShare = reader.createStatement()) {
                update.execute("UPDATE parent SET note = 'b', id = id WHERE id = 1");
                keyShare.execute("SELECT 1 FROM parent WHERE id = 1 FOR KEY SHARE NOWAIT");
                return true;
            } catch (SQLException locked) {
                if (!"55P03".equals(locked.getSQLState())) throw locked;
                return false;
            } finally {
                reader.rollback();
                writer.rollback();
            }
        }
    }

    private static TestDatabase freshDatabase() {
        return TestDatabaseCleanup.createDatabase(
                "guard_trigger_timing_" + UUID.randomUUID().toString().replace("-", ""));
    }

    private static Connection connect(TestDatabase database) throws SQLException {
        return DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
    }
}
