package de.tum.cit.aet.hephaestus.core.database;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * #5277: an answer stored before repositories were bound to its basis gets a row for each repository that it loaded or
 * fetched, when the workspace still holds the repository. A fetch counts at every path that the driver resolves into
 * the context folder. A failed call, a repository that the workspace no longer holds, a repository of another host, a
 * file of a loaded checkout, an issue that the developer could not read, and an id too large for a number bind
 * nothing, and none of them stops the upgrade.
 */
@Tag("database")
class RepositorySourceBackfillMigrationTest {

    private static final String CHANGELOG = "-feat-scm-source-erasure-edges.xml";
    private static final String TURN = "00000000-0000-0000-0000-000000979001";
    private static final String RUN = "00000000-0000-0000-0000-000000979002";
    private static final String BASIS = "00000000-0000-0000-0000-000000979003";
    private static final long API = 979411;
    private static final long PLANNING = 979412;
    private static final long RELEASED = 979413;
    private static final long FAILED_LOAD = 979414;
    private static final long ALIASED = 979416;
    private static final long DOTTED = 979417;
    private static final long CHECKOUT = 979418;
    private static final long UNREADABLE = 979419;
    private static final long PULLS = 979420;

    @Test
    void shouldBindTheRepositoriesThatAnEarlierAnswerLoadedOrFetchedAndTheWorkspaceStillHolds() throws Exception {
        String name = "repository_sources_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        NativePracticeFixture.seedFeedbackParent(owner);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO identity_provider(id,type,server_url)
                VALUES(979401,'GITHUB','https://github.example.test'),(979402,'GITLAB','https://gitlab.example.test');
                INSERT INTO repository(id,name,name_with_owner,is_archived,is_disabled,is_private,native_id,provider_id)
                VALUES(979411,'api','acme/api',false,false,true,1,979401),
                      (979412,'planning','acme/planning',false,false,true,2,979401),
                      (979413,'old','acme/old',false,false,true,3,979401),
                      (979414,'tool','acme/tool',false,false,true,4,979401),
                      (979415,'api','acme/api',false,false,true,5,979402),
                      (979416,'aliased','acme/aliased',false,false,true,6,979401),
                      (979417,'dotted','acme/dotted',false,false,true,7,979401),
                      (979418,'checkout','acme/checkout',false,false,true,8,979401),
                      (979419,'closed','acme/closed',false,false,true,9,979401),
                      (979420,'pulls','acme/pulls',false,false,true,10,979401);
                INSERT INTO item(id,workspace_id,kind,source_id)
                VALUES(979421,978001,'scm.repository',979411),(979422,978001,'scm.repository',979412),
                      (979424,978001,'scm.repository',979414),(979425,978001,'scm.repository',979415),
                      (979426,978001,'scm.repository',979416),(979427,978001,'scm.repository',979417),
                      (979428,978001,'scm.repository',979418),(979429,978001,'scm.repository',979419),
                      (979430,978001,'scm.repository',979420);
                -- The developer's provider user, as a sign-in links it.
                INSERT INTO "user"(id,native_id,provider_id,login,type) VALUES(979501,9001,979401,'dev','USER');
                INSERT INTO identity(id,account_id,provider_id,provider_user_key,linked_via)
                VALUES(979502,978003,979401,'9001','SIGN_IN');
                INSERT INTO item(id,workspace_id,kind,source_id,removed_at)
                VALUES(979423,978001,'scm.repository',979413,now());
                INSERT INTO issue(id,issue_type,number,comments_count,is_locked,native_id,provider_id,repository_id)
                VALUES(979432,'ISSUE',7,0,false,32,979401,979412);
                INSERT INTO issue(id,issue_type,number,comments_count,is_locked,native_id,provider_id,repository_id,
                 parent_issue_id,author_id)
                VALUES(979431,'ISSUE',1,0,false,31,979401,979411,979432,979501);
                INSERT INTO issue(id,issue_type,number,comments_count,is_locked,native_id,provider_id,repository_id,
                 author_id)
                VALUES(979433,'PULL_REQUEST',2,0,false,33,979401,979413,979501),
                      (979434,'ISSUE',3,0,false,34,979401,979416,979501),
                      (979435,'ISSUE',4,0,false,35,979401,979417,NULL),
                      (979436,'ISSUE',5,0,false,36,979401,979418,979501),
                      (979437,'ISSUE',6,0,false,37,979401,979419,NULL),
                      (979438,'PULL_REQUEST',8,0,false,38,979401,979420,979501);
                -- The developer is assigned to the dotted issue, and to nothing of the closed repository.
                INSERT INTO issue_assignee(issue_id,user_id) VALUES(979435,979501);
                """);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,attempt,lease_epoch,available_at,
                 start_within_seconds,created_at,started_at,ended_at,stop_reason)
                VALUES('%1$s',978001,'TURN','INTERACTIVE','conversation:00000000-0000-0000-0000-000000978051','ENDED',
                 0,1,'2026-01-01T00:00:00Z',180,'2026-01-01T00:00:00Z','2026-01-01T00:00:00Z','2026-01-01T00:01:00Z',
                 'COMPLETED');
                INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,attempt,
                 run_id,started_at,finished_at,created_at,basis_id)
                VALUES('%2$s',978001,'00000000-0000-0000-0000-000000978051',978003,'native-turn-979','DONE','APP',1,
                 '%1$s','2026-01-01T00:00:00Z','2026-01-01T00:01:00Z','2026-01-01T00:00:00Z','%3$s');
                """.formatted(RUN, TURN, BASIS));
        answer(owner, 20, call("c1", "load_context", "repos/github.example.test/acme/api@pull/2"));
        answer(owner, 21, call("c2", "load_context", " repos/gitlab.example.test/acme/api/ "));
        answer(owner, 22, call("c3", "load_context", "repos/github.example.test/acme/old"));
        answer(owner, 23, call("c4", "load_context", "repos/github.example.test/acme/tool"));
        failedResult(owner, 24, "c4");
        answer(owner, 25, call("c5", "read", "./inputs/context/issue/979431.json"));
        answer(owner, 26, call("c6", "read", "inputs/context/merge_readiness/979433.json"));
        answer(owner, 27, call("c7", "read", "inputs/context/issue/99999999999999999999.json"));
        answer(owner, 28, call("c8", "read", "/workspace/work/inputs//context/./issue/979434.json"));
        answer(owner, 29, call("c9", "read", "inputs/context/notes/../issue/979435.json"));
        answer(owner, 30, call("c10", "read", "repos/github.example.test/acme/api/inputs/context/issue/979436.json"));
        answer(owner, 31, call("c11", "read", "inputs/context/issue/979437.json"));
        answer(owner, 32, call("c12", "read", "inputs/context/merge_readiness/979438.json"));

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(owner, """
                        SELECT source_id || ' ' || via || ' ' || turn_id FROM basis_source_edge
                        WHERE basis_id='%s' AND source_kind='REPOSITORY' ORDER BY source_id, via
                        """.formatted(BASIS)))
                .as("the loaded repository on each host, the fetched issue with its parent's repository, the issues"
                        + " fetched through an absolute path and a dir/.. path, and the developer's pull request")
                .containsExactly(
                        API + " FETCH " + TURN,
                        API + " LOAD " + TURN,
                        PLANNING + " FETCH " + TURN,
                        "979415 LOAD " + TURN,
                        ALIASED + " FETCH " + TURN,
                        DOTTED + " FETCH " + TURN,
                        PULLS + " FETCH " + TURN);
        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT count(*) FROM basis_source_edge WHERE source_id IN (" + RELEASED + "," + FAILED_LOAD
                                + "," + CHECKOUT + "," + UNREADABLE + ")"))
                .as("a released repository, a failed load, a checkout file and an issue the developer could not read"
                        + " bind nothing")
                .containsExactly("0");
    }

    private static String call(String id, String tool, String path) {
        return "{\"type\":\"toolCall\",\"id\":\"" + id + "\",\"name\":\"" + tool + "\",\"arguments\":{\"path\":\""
                + path + "\"}}";
    }

    private static void answer(PostgreSQLTestContainer.TestDatabase database, int seq, String call) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,payload,
                 turn_id,basis_id,created_at)
                VALUES('00000000-0000-0000-0000-000000979%1$03d',978001,'00000000-0000-0000-0000-000000978051',978003,
                 %1$d,'ANSWER','APP','',
                 '{"type":"message","id":"a%1$d","message":{"role":"assistant","content":[%2$s]}}'::jsonb,
                 '%3$s','%4$s','2026-01-01T00:00:30Z');
                """.formatted(seq, call, TURN, BASIS));
    }

    private static void failedResult(PostgreSQLTestContainer.TestDatabase database, int seq, String callId) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,payload,
                 turn_id,created_at)
                VALUES('00000000-0000-0000-0000-000000979%1$03d',978001,'00000000-0000-0000-0000-000000978051',978003,
                 %1$d,'TOOL_RESULT','APP','',
                 '{"type":"message","id":"r%1$d","message":{"role":"toolResult","toolCallId":"%2$s",
                 "toolName":"load_context","isError":true,"content":[{"type":"text","text":"Failed."}]}}'::jsonb,
                 '%3$s','2026-01-01T00:00:31Z');
                """.formatted(seq, callId, TURN));
    }
}
