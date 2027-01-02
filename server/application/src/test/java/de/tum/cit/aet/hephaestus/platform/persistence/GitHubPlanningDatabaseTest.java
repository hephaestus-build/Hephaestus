package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.execute;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.withHistory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** A discussion (item 11), a second discussion (item 12) and a project (item 13) of one connection. */
@Tag("database")
class GitHubPlanningDatabaseTest {
    private static final String ROWS = """
            INSERT INTO item(id,workspace_id,kind,source_tool,server_id,native_id) VALUES
                (11,992101,'github.discussion','GITHUB',992102,'D1'),
                (12,992101,'github.discussion','GITHUB',992102,'D2'),
                (13,992101,'github.project','GITHUB',992102,'P1');
            INSERT INTO item_connection(workspace_id,connection_id,item_id,source_tool,server_id)
            SELECT 992101,992700,id,'GITHUB',992102 FROM item WHERE id IN (11,12,13);
            INSERT INTO github.discussion(workspace_id,connection_id,id,item_id,number,author_subject,title,body,
                category_id,category,answerable,closed,created_at,updated_at,observed_at,url)
            SELECT 992101,992700,native_id,id,id,'7','Retry','Which limit?','C1','Q&A',true,false,now(),now(),now(),'u'
            FROM item WHERE id IN (11,12);
            INSERT INTO github.discussion_comment(workspace_id,connection_id,id,item_id,parent_id,author_subject,body,
                created_at,updated_at,url) VALUES
                (992101,992700,'C1',11,NULL,'8','Three.',now(),now(),'u'),
                (992101,992700,'C2',11,'C1','7','Thanks.',now(),now(),'u'),
                (992101,992700,'C3',12,NULL,'8','Five.',now(),now(),'u');
            UPDATE github.discussion SET answer_id='C1',chosen_by_subject='7',answer_chosen_at=now() WHERE id='D1';
            INSERT INTO github.project(workspace_id,connection_id,id,item_id,owner_id,number,creator_subject,title,
                closed,created_at,updated_at,observed_at,url)
            VALUES(992101,992700,'P1',13,'O1',1,'7','Roadmap',false,now(),now(),now(),'u');
            INSERT INTO github.project_item(workspace_id,connection_id,id,item_id,member_item_id,archived,updated_at)
            VALUES(992101,992700,'I1',13,11,false,now());
            INSERT INTO github.project_field(workspace_id,connection_id,id,item_id,name,data_type) VALUES
                (992101,992700,'F1',13,'Area','MULTI_SELECT'),(992101,992700,'F2',13,'Sprint','ITERATION'),
                (992101,992700,'F3',13,'Points','NUMBER');
            INSERT INTO github.project_field_option(workspace_id,connection_id,field_id,id,name,start_date,duration) VALUES
                (992101,992700,'F1','A','Server',NULL,NULL),(992101,992700,'F2','S1','Sprint 1','2027-01-04',14);
            INSERT INTO github.project_field_value(workspace_id,connection_id,id,membership_id,field_id,creator_subject,
                options,updated_at) VALUES
                (992101,992700,'V1','I1','F1','7','[{"id":"A","name":"Server"}]',now()),
                (992101,992700,'V2','I1','F2','7','[{"id":"S1","name":"Sprint 1"}]',now());
            INSERT INTO github.project_status_update(workspace_id,connection_id,id,item_id,creator_subject,body,
                created_at,updated_at)
            VALUES(992101,992700,'U1',13,'7','On track.',now(),now());
            INSERT INTO github.label(id,server_id,name,color) SELECT 881,server_id,'bug','d73a4a' FROM item WHERE id=11;
            INSERT INTO github.discussion_label(workspace_id,connection_id,discussion_id,label_id)
            VALUES(992101,992700,'D1',881);
            UPDATE item_connection SET words=to_tsvector('simple','retry') WHERE item_id IN (11,12,13);
            INSERT INTO item_relation(workspace_id,connection_id,from_item_id,from_part_type,from_part_key,
                from_version,type,to_item_id,origin) VALUES
                (992101,992700,11,'text','1','v1','mentions',4,'TEXT'),
                (992101,992700,11,'comment','C2','v1','mentions',4,'TEXT'),
                (992101,992700,12,'text','1','v1','mentions',4,'TEXT'),
                (992101,992700,13,'text','1','v1','mentions',4,'TEXT'),
                (992101,992700,13,'github.status_update','U1','v1','mentions',4,'TEXT');
            """;

    private static TestDatabase database() throws Exception {
        var database = withHistory("prod");
        execute(database, ROWS);
        return database;
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "UPDATE github.discussion SET answer_id='C3' WHERE id='D1' | fk_discussion_answer",
                "UPDATE github.discussion SET answer_id=NULL WHERE id='D1' | ck_discussion_answer",
                "UPDATE github.discussion_comment SET parent_id='C3' WHERE id='C2' | fk_discussion_comment_parent",
                "UPDATE github.discussion_comment SET parent_id='C2' WHERE id='C2' | ck_discussion_comment_parent",
                "UPDATE github.discussion_comment SET deleted_at=now() WHERE id='C2' | ck_discussion_comment_deleted",
                "UPDATE github.project_field_option SET duration=NULL WHERE id='S1' | ck_project_field_option_iteration",
                "UPDATE github.project_field_value SET text_value='x' WHERE id='V2' | ck_project_field_value_one",
                "UPDATE github.project_field_value SET field_id='F1' WHERE id='V2' | uk_project_field_value",
            })
    void shouldRefuseARowThatGitHubCannotHave(String write, String rule) throws Exception {
        var database = database();
        assertThatThrownBy(() -> execute(database, write)).hasStackTraceContaining(rule);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "UPDATE github.discussion SET title=NULL,body=NULL WHERE id='D1' | 11",
                "UPDATE github.discussion_comment SET body=NULL WHERE id='C2' | 11",
                "DELETE FROM github.discussion_comment WHERE id='C2' | 11",
                "UPDATE github.project SET title=NULL WHERE id='P1' | 13",
                "UPDATE github.project_status_update SET body=NULL WHERE id='U1' | 13",
                "DELETE FROM github.project_status_update WHERE id='U1' | 13",
            })
    void shouldClearTheWordsOfOnlyTheItemThatLostText(String write, String item) throws Exception {
        var database = database();
        execute(database, write);
        assertThat(column(
                        database, "SELECT item_id FROM item_connection WHERE item_id IN (11,12,13) AND words IS NULL"))
                .containsExactly(item);
        assertThat(column(database, """
                SELECT id FROM item WHERE id IN (11,12,13) AND NOT EXISTS (
                    SELECT FROM item_relation WHERE from_item_id=item.id)
                """)).containsExactly(item);
    }

    @Test
    void shouldKeepTheWordsWhenOnlyTheStateChanges() throws Exception {
        var database = database();
        execute(database, "UPDATE github.discussion SET closed=true; UPDATE github.project SET closed=true");
        assertThat(column(
                        database, "SELECT item_id FROM item_connection WHERE item_id IN (11,12,13) AND words IS NULL"))
                .isEmpty();
    }

    @Test
    void shouldShowAProjectItemAsARelationWithoutTheValuesOfAnErasedPerson() throws Exception {
        var database = database();
        execute(database, "UPDATE github.project_item SET updated_at='2027-01-04T10:00:00Z'");
        execute(database, """
                INSERT INTO github.project_field_value(workspace_id,connection_id,id,membership_id,field_id,
                    creator_subject,number_value,updated_at) VALUES(992101,992700,'V3','I1','F3','8',5,now())
                """);
        String edge = """
                SELECT e.key || ' ' || e.from_item_id || ' ' || e.type || ' ' || e.to_item_id FROM relation_edge e
                WHERE e.type='planned_in' AND %s
                UNION ALL
                SELECT f.key || '=' || f.value FROM relation_edge e, jsonb_each_text(e.fields) f
                WHERE e.type='planned_in' AND %<s
                """;
        String[] expected = {
            "I1 11 planned_in 13",
            "membership=I1",
            "archived=false",
            "updatedAt=2027-01-04T10:00:00Z",
            "F1:Area:A=Server",
            "F2:Sprint:S1=Sprint 1",
            "F2:Sprint:S1:start=2027-01-04",
            "F2:Sprint:S1:duration=14",
            "F3:Points:value=5"
        };
        assertThat(column(database, edge.formatted("e.from_item_id=11"))).containsExactlyInAnyOrder(expected);
        assertThat(column(database, edge.formatted("e.to_item_id=13"))).containsExactlyInAnyOrder(expected);
        execute(database, """
                INSERT INTO identity_restriction(id,server_id,provider_user_key,kind)
                VALUES(gen_random_uuid(),992102,'7','ERASED')
                """);
        assertThat(column(database, edge.formatted("e.to_item_id=13")))
                .containsExactlyInAnyOrder(
                        "I1 11 planned_in 13",
                        "membership=I1",
                        "archived=false",
                        "updatedAt=2027-01-04T10:00:00Z",
                        "F3:Points:value=5");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "DELETE FROM github.discussion; DELETE FROM github.project",
                "DELETE FROM item_connection WHERE item_id IN (11,12,13)"
            })
    void shouldDeleteEveryRowOfADiscussionAndAProject(String write) throws Exception {
        var database = database();
        execute(database, write);
        assertThat(column(database, """
                SELECT id FROM github.discussion UNION ALL SELECT id FROM github.discussion_comment
                UNION ALL SELECT discussion_id FROM github.discussion_label
                UNION ALL SELECT id FROM github.project UNION ALL SELECT id FROM github.project_item
                UNION ALL SELECT id FROM github.project_field UNION ALL SELECT id FROM github.project_field_option
                UNION ALL SELECT id FROM github.project_field_value
                UNION ALL SELECT id FROM github.project_status_update
                """)).isEmpty();
    }
}
