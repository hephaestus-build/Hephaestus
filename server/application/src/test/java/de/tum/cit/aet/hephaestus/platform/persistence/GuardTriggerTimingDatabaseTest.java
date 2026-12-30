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
                    "account.account_status_narrows_authority",
                    "raises the account generation by setting NEW.authority_generation"),
            Map.entry(
                    "workspace.workspace_status_narrows_authority",
                    "raises the workspace generation by setting NEW.authority_generation"),
            Map.entry(
                    "workspace.trg_reserve_workspace_slug",
                    "fires for a changed slug only, and a changed key column takes the stronger lock anyway"),
            Map.entry(
                    "connection.connection_counts_repository_access",
                    "counts a change of the access by setting NEW.repository_access_generation"),
            Map.entry(
                    "repository_to_monitor.repository_proof_generation_changed",
                    "sets NEW.proof_generation_at without a second write that can lock the connection"),
            Map.entry(
                    "repository_to_monitor.repository_proof_change_time",
                    "sets NEW.proof_changed_at without a second write that can lock the connection"),
            Map.entry(
                    "membership.membership_join_ends_never_joined",
                    "clears the mark of a contributor who joins by setting NEW.never_joined"),
            Map.entry("membership.membership_last_left", "keeps when the member last left by setting NEW.last_left_at"),
            Map.entry("problem.problem_parent_touch", "locks the parent result before the problem row, parent first"),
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
                    "user.trg_user_keeps_erasure_tombstone",
                    "keeps an erased person's tombstone by setting NEW.login and clearing the profile"),
            Map.entry(
                    "organization_membership.trg_organization_membership_skips_erased_user",
                    "skips an erased person's row by returning NULL; no foreign key references the table"),
            Map.entry(
                    "team_inherited_member.trg_team_inherited_member_skips_erased_user",
                    "skips an erased person's row by returning NULL; no foreign key references the table"),
            Map.entry(
                    "team_membership.trg_team_membership_skips_erased_user",
                    "skips an erased person's row by returning NULL; no foreign key references the table"),
            Map.entry(
                    "repository_collaborator.trg_repository_collaborator_skips_erased_user",
                    "skips an erased person's row by returning NULL; no foreign key references the table"),
            Map.entry(
                    "issue_assignee.trg_issue_assignee_skips_erased_user",
                    "skips an erased person's row by returning NULL; no foreign key references the table"),
            Map.entry(
                    "item_person.trg_item_person_skips_erased_user",
                    "skips an erased person's row by returning NULL; no foreign key references the table"),
            Map.entry(
                    "pull_request_requested_reviewers.trg_pull_request_requested_reviewers_skips_erased_user",
                    "skips an erased person's row by returning NULL; no foreign key references the table"),
            Map.entry(
                    "issue.trg_issue_merger_skips_erased_user",
                    "clears an erased merger by setting NEW.merged_by_id; no writer names an unchanged key column"),
            Map.entry(
                    "issue.trg_issue_closer_skips_erased_user",
                    "clears an erased closer by setting NEW.closed_by_id; no writer names an unchanged key column"),
            Map.entry(
                    "pull_request_requested_reviewers.trg_requested_reviewer_requester_skips_erased_user",
                    "clears an erased requester by setting NEW.requested_by_id; no foreign key references the table"),
            Map.entry(
                    "pull_request_requested_team.trg_requested_team_requester_skips_erased_user",
                    "clears an erased requester by setting NEW.requested_by_id; no foreign key references the table"),
            Map.entry(
                    "pull_request_review_thread.trg_review_thread_resolver_skips_erased_user",
                    "clears an erased resolver by setting NEW.resolved_by_id; no writer names an unchanged key column"),
            Map.entry(
                    "item_event.trg_item_event_actor_skips_erased_user",
                    "clears an erased actor by setting NEW.actor_user_id; no writer names an unchanged key column"),
            Map.entry(
                    "git_commit.trg_git_commit_author_marks_erased",
                    "marks an erased author by setting NEW.author_erased; no writer names an unchanged key column"),
            Map.entry(
                    "git_commit.trg_git_commit_committer_marks_erased",
                    "marks an erased committer by setting NEW.committer_erased; no writer names an unchanged key column"),
            Map.entry(
                    "git_commit.trg_git_commit_keeps_erased",
                    "rewrites NEW: keeps the marks and clears what they stand for; no writer names an unchanged key column"),
            Map.entry(
                    "issue.trg_issue_keeps_authored_text_erased",
                    "rewrites NEW: keeps the mark and redacts a marked row or an erased author's text"),
            Map.entry(
                    "milestone.trg_milestone_keeps_authored_text_erased",
                    "rewrites NEW: keeps the mark and redacts a marked row or an erased creator's text"),
            Map.entry(
                    "issue_comment.trg_issue_comment_keeps_authored_text_erased",
                    "rewrites NEW: keeps the mark and redacts a marked row or an erased author's text"),
            Map.entry(
                    "pull_request_review.trg_pull_request_review_keeps_authored_text_erased",
                    "rewrites NEW: keeps the mark and redacts a marked row or an erased author's text and GitLab ID"),
            Map.entry(
                    "pull_request_review_comment.trg_pull_request_review_comment_keeps_authored_text_erased",
                    "rewrites NEW: keeps the mark and redacts a marked row or an erased author's text"));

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
        var database = PracticeMigrationFixture.migratedDatabase("prod");

        assertThat(PracticeMigrationFixture.column(database, BEFORE_UPDATE_ROW_TRIGGERS))
                .as("BEFORE UPDATE row triggers; a guard that only validates belongs AFTER the write")
                .containsExactlyInAnyOrderElementsOf(BEFORE_UPDATE_TRIGGERS.keySet());
    }

    @Test
    void shouldEndAReaderListingWithoutWaitingForTheConnectionLock() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                    VALUES (997114,'proof-times','Proof times','proof-times','ORG','ACTIVE');
                INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,server_url,origin,
                                       github_installation_id,config)
                    VALUES (997114,997114,'GITHUB','997114','ACTIVE','https://github.com','https://github.com',
                            997114,'{"mode":"GITHUB_APP"}');
                INSERT INTO repository_to_monitor(id,workspace_id,connection_id,provider_id,generated_paths,
                        name_with_owner,native_id,visibility_class,proof_state,proof_reason,proof_connection_id,
                        proof_access_generation,proof_generation_at,proof_changed_at)
                    SELECT 997114,997114,997114,id,'[]','course/proof-times',997114,'RESTRICTED','PROVEN',
                           'READERS_LISTED',997114,1,'2000-01-01','2000-01-01'
                    FROM identity_provider WHERE type='GITHUB' AND server_url='https://github.com';
                INSERT INTO resource_reader(workspace_id,repository_to_monitor_id,provider_id,reader_native_id)
                    SELECT workspace_id,id,provider_id,11 FROM repository_to_monitor WHERE id=997114;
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
                        SELECT public.end_repository_listings(provider_id, native_id)
                        FROM repository_to_monitor WHERE id=997114
                        """)) {
                    assertThat(ended.next()).isTrue();
                    assertThat(ended.getInt(1)).isOne();
                }
            } finally {
                suspension.rollback();
            }
        }

        assertThat(PracticeMigrationFixture.column(database, """
                SELECT proof_generation::text FROM repository_to_monitor
                WHERE id=997114 AND proof_generation_at > '2000-01-01' AND proof_changed_at > '2000-01-01'
                  AND NOT EXISTS (SELECT FROM resource_reader WHERE repository_to_monitor_id=997114)
                """)).containsExactly("1");
    }

    /** The reason for the rule: the foreign-key check of a referencing write takes FOR KEY SHARE on the row. */
    @Test
    void shouldLetAForeignKeyCheckPassAnUpdateThatNamesTheKeyOnlyWithoutABeforeUpdateTrigger() throws Exception {
        var database = freshDatabase();
        PracticeMigrationFixture.execute(database, """
                CREATE TABLE parent (id int PRIMARY KEY, note text, slug text);
                INSERT INTO parent VALUES (1, 'a');
                CREATE FUNCTION pass() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RETURN NEW; END $$;
                CREATE TRIGGER guard AFTER UPDATE ON parent FOR EACH ROW EXECUTE FUNCTION pass();
                """);
        assertThat(keyShareWhileTheKeyIsNamed(database)).isTrue();

        PracticeMigrationFixture.execute(database, """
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
