package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Entries: 1 and 3 are competencies, 2 is an active practice of competency 1 with a draft, 4 is a practice of the
 * other workspace. Versions: 12 is published, 13 is the draft of the same practice.
 */
@Tag("database")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LearningEntriesDatabaseTest {
    private TestDatabase owner;

    @BeforeAll
    void entries() {
        owner = learning();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '"', textBlock = """
        unknown kind             | INSERT INTO learning_entry(workspace_id,kind,key) VALUES (979801,'GUIDE','a-guide')                                             | ck_learning_entry_kind
        short key                | INSERT INTO learning_entry(workspace_id,kind,key) VALUES (979801,'PRACTICE','ab')                                              | ck_learning_entry_key
        key of another kind      | INSERT INTO learning_entry(workspace_id,kind,key) VALUES (979801,'PRACTICE','testing')                                        | uk_learning_entry_key
        look of a practice       | UPDATE learning_entry SET icon='star' WHERE id=2                                                                              | ck_learning_entry_look
        active without a text    | UPDATE learning_entry SET state='ACTIVE' WHERE id=3                                                                           | ck_learning_entry_current
        back to draft            | UPDATE learning_entry SET state='DRAFT' WHERE id=2                                                                            | ck_learning_entry_current
        catalog without decision | UPDATE learning_entry SET catalog_key='small-change' WHERE id=2                                                               | ck_learning_entry_catalog
        draft as current text    | UPDATE learning_entry SET current_version_id=13 WHERE id=2                                                                    | current_version_id points to a draft
        draft as catalog text    | UPDATE learning_entry SET catalog_key='small-change',catalog_version_id=13 WHERE id=2                                         | catalog_version_id points to a draft
        text of another entry    | UPDATE learning_entry SET state='ACTIVE',current_version_id=12 WHERE id=3                                                     | fk_learning_entry_current_version
        linked practice changes kind | UPDATE learning_entry SET kind='COMPETENCY' WHERE id=2                                                                     | fk_competency_material_material
        second draft             | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,number,name,summary) VALUES (979801,2,3,'P','s')            | uk_learning_entry_version_draft
        number twice             | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,number,name,summary,published_at) VALUES (979801,2,1,'P','s',now()) | uk_learning_entry_version_number
        version of another workspace | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,number,name,summary) VALUES (979801,4,1,'P','s')        | fk_learning_entry_version_entry
        blank page               | UPDATE learning_entry_version SET page=' ',revision=nextval('learning_draft_revision_seq') WHERE id=13                                                             | learning_entry_version_page_check
        published text changes   | UPDATE learning_entry_version SET page='Other',revision=nextval('learning_draft_revision_seq') WHERE id=12                                                         | a published version stays as it is
        published text goes      | DELETE FROM learning_entry_version WHERE id=12                                                                                | a published version stays as it is
        published text gets an author | UPDATE learning_entry_version SET created_by_id=979805 WHERE id=12                                                        | a published version stays as it is
        save without a revision  | UPDATE learning_entry_version SET page='Other' WHERE id=13                                                                    | a save of a draft needs a new revision
        catalog change of a workspace | INSERT INTO config_audit_event(workspace_id,actor_kind,entity_type,entity_id,action,changed_keys) VALUES (979801,'SYSTEM','LEARNING_CATALOG_ENTRY','testing','CREATED','{}') | ck_config_audit_event_scope
        entry change of no workspace | INSERT INTO config_audit_event(actor_kind,entity_type,entity_id,action,changed_keys) VALUES ('SYSTEM','LEARNING_ENTRY','1','CREATED','{}') | ck_config_audit_event_scope
        picture of a published text | INSERT INTO learning_entry_picture(workspace_id,learning_entry_version_id,file_name,svg) VALUES (979801,12,'b.svg','<svg/>') | a published version stays as it is
        picture moves            | UPDATE learning_entry_picture SET learning_entry_version_id=12 WHERE learning_entry_version_id=13                             | a picture stays with its version
        catalog entry without a text | INSERT INTO learning_catalog_entry(key,kind,base) VALUES ('testing','COMPETENCY','{}')                                     | ck_learning_catalog_entry_changed
        place of a practice in the catalog | INSERT INTO learning_catalog_entry(key,kind,position) VALUES ('small-change','PRACTICE',1)                           | ck_learning_catalog_entry_place
        picture name             | INSERT INTO learning_entry_picture(workspace_id,learning_entry_version_id,file_name,svg) VALUES (979801,13,'../a.svg','<svg/>') | learning_entry_picture_file_name_check
        practice as competency   | INSERT INTO competency_material(workspace_id,competency_id,material_id,material_kind,position) VALUES (979801,2,2,'PRACTICE',1) | fk_competency_material_competency
        competency as material   | INSERT INTO competency_material(workspace_id,competency_id,material_id,material_kind,position) VALUES (979801,1,3,'COMPETENCY',1) | ck_competency_material_material
        competency called practice | INSERT INTO competency_material(workspace_id,competency_id,material_id,material_kind,position) VALUES (979801,1,3,'PRACTICE',1) | fk_competency_material_material
        material of another workspace | INSERT INTO competency_material(workspace_id,competency_id,material_id,material_kind,position) VALUES (979801,1,4,'PRACTICE',1) | fk_competency_material_material
        same link twice          | INSERT INTO competency_material(workspace_id,competency_id,material_id,material_kind,position) VALUES (979801,1,2,'PRACTICE',1) | competency_material_pkey
        """)
    void shouldRefuse(String rule, String sql, String refusal) {
        assertThatThrownBy(() -> PracticeDatabase.execute(owner, sql)).as(rule).hasStackTraceContaining(refusal);
    }

    @Test
    void shouldSaveAndPublishADraftAndDeleteAnEntryWithEverythingOfIt() {
        var database = learning();

        PracticeDatabase.execute(database, """
            INSERT INTO competency_material(workspace_id,competency_id,material_id,material_kind,position)
            VALUES (979801,3,2,'PRACTICE',0);
            INSERT INTO learning_entry_version(id,workspace_id,learning_entry_id,number,name,summary,page,from_catalog)
            VALUES (14,979801,2,3,'Small change','Keep it small.','From the catalog',true);
            UPDATE learning_entry_version SET published_at=now(),revision=nextval('learning_draft_revision_seq') WHERE id=14;
            UPDATE learning_entry_version SET page='Second',revision=nextval('learning_draft_revision_seq') WHERE id=13;
            UPDATE learning_entry_version SET published_at=now(),revision=nextval('learning_draft_revision_seq') WHERE id=13;
            UPDATE learning_entry SET current_version_id=13 WHERE id=2
            """);
        assertThat(PracticeDatabase.column(
                        database,
                        "SELECT concat_ws(' ', v.number, v.page) FROM learning_entry e"
                                + " JOIN learning_entry_version v ON v.id=e.current_version_id WHERE e.id=2"))
                .containsExactly("2 Second");

        assertThatCode(() -> PracticeDatabase.execute(database, "DELETE FROM learning_entry WHERE id=2"))
                .doesNotThrowAnyException();
        assertThat(PracticeDatabase.column(database, """
            SELECT concat_ws(' ', (SELECT count(*) FROM learning_entry), (SELECT count(*) FROM learning_entry_version),
                             (SELECT count(*) FROM learning_entry_picture), (SELECT count(*) FROM competency_material))
            """)).containsExactly("3 0 0 0");
    }

    private static TestDatabase learning() {
        var name = "learning_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var migrated = PostgreSQLTestContainer.asOwner(database);
        PostgreSQLTestContainer.migrateDatabase(migrated, "prod");
        NativeOrganization.seed(migrated);
        NativeOrganization.workspaces(migrated, 979801, 979802);
        var owner = NativeOrganization.bind(migrated);
        PracticeDatabase.execute(owner, """
            INSERT INTO learning_entry(id,workspace_id,kind,key)
            VALUES (1,979801,'COMPETENCY','testing'),(2,979801,'PRACTICE','small-change'),
                   (3,979801,'COMPETENCY','review'),(4,979802,'PRACTICE','small-change');
            INSERT INTO learning_entry_version(id,workspace_id,learning_entry_id,number,name,summary,page,published_at)
            VALUES (12,979801,2,1,'Small change','Keep it small.','First',now()),
                   (13,979801,2,2,'Small change','Keep it small.','Draft',NULL);
            INSERT INTO learning_entry_picture(workspace_id,learning_entry_version_id,file_name,svg)
            VALUES (979801,13,'a.svg','<svg/>');
            UPDATE learning_entry SET state='ACTIVE',current_version_id=12 WHERE id=2;
            INSERT INTO competency_material(workspace_id,competency_id,material_id,material_kind,position)
            VALUES (979801,1,2,'PRACTICE',0);
            ALTER TABLE learning_entry ALTER COLUMN id RESTART WITH 1000;
            ALTER TABLE learning_entry_version ALTER COLUMN id RESTART WITH 1000
            """);
        return owner;
    }
}
