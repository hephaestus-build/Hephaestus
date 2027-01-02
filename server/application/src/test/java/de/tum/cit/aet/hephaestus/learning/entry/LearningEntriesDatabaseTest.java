package de.tum.cit.aet.hephaestus.learning.entry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase;
import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Entries: 1 and 3 are competencies, 2 is an active practice of competency 1 with a draft, 4 is a practice of the
 * other workspace, 5 to 8 are one of each other type that a test needs, and each type has one entry a-... and one b-...
 * Versions: 12 is published, 13 is the draft of the same practice, 18 is a published example in an item.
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
        unknown type                       | INSERT INTO learning_entry(workspace_id,type,key) VALUES (979801,'LESSON','a-lesson') | ck_learning_entry_type
        short key                          | INSERT INTO learning_entry(workspace_id,type,key) VALUES (979801,'PRACTICE','ab') | ck_learning_entry_key
        key of another type                | INSERT INTO learning_entry(workspace_id,type,key) VALUES (979801,'PRACTICE','testing') | uk_learning_entry_key
        another type                       | UPDATE learning_entry SET type='CASE' WHERE id=7 | an entry keeps its key and its type
        another key                        | UPDATE learning_entry SET key='smaller-change' WHERE id=2 | an entry keeps its key and its type
        look of a practice                 | UPDATE learning_entry SET icon='star' WHERE id=2 | ck_learning_entry_look
        look of a learning outcome         | UPDATE learning_entry SET color='sky' WHERE id=5 | ck_learning_entry_look
        competency without a place         | UPDATE learning_entry SET position=NULL WHERE id=1 | ck_learning_entry_position
        place of a learning outcome        | UPDATE learning_entry SET position=1 WHERE id=5 | ck_learning_entry_position
        active without a text              | UPDATE learning_entry SET state='ACTIVE' WHERE id=3 | ck_learning_entry_current
        back to draft                      | UPDATE learning_entry SET state='DRAFT' WHERE id=2 | ck_learning_entry_current
        catalog without decision           | UPDATE learning_entry SET catalog_key='small-change' WHERE id=2 | ck_learning_entry_catalog
        draft as current text              | UPDATE learning_entry SET current_version_id=13 WHERE id=2 | current_version_id points to a draft
        draft as catalog text              | UPDATE learning_entry SET catalog_key='small-change',catalog_version_id=13 WHERE id=2 | catalog_version_id points to a draft
        text of another entry              | UPDATE learning_entry SET state='ACTIVE',current_version_id=12 WHERE id=3 | fk_learning_entry_current_version
        second draft                       | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,source) VALUES (979801,2,'PRACTICE',3,'P','s','PAGE') | uk_learning_entry_version_draft
        number twice                       | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,page,source,published_at) VALUES (979801,2,'PRACTICE',1,'P','s','p','PAGE',now()) | uk_learning_entry_version_number
        version of another workspace       | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,source) VALUES (979801,4,'PRACTICE',1,'P','s','PAGE') | fk_learning_entry_version_entry
        version of another type            | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary) VALUES (979801,7,'COMPETENCY',1,'P','s') | fk_learning_entry_version_entry
        blank page                         | UPDATE learning_entry_version SET page=' ',revision=nextval('learning_draft_revision_seq') WHERE id=13 | learning_entry_version_page_check
        activity without an end            | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,published_at) VALUES (979801,6,'ACTIVITY',1,'A','s',now()) | ck_learning_entry_version_activity
        end of a practice                  | UPDATE learning_entry_version SET done_when='Later',revision=nextval('learning_draft_revision_seq') WHERE id=13 | ck_learning_entry_version_activity
        no minutes                         | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,minutes) VALUES (979801,6,'ACTIVITY',1,'A','s',0) | learning_entry_version_minutes_check
        source of an activity              | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,source) VALUES (979801,6,'ACTIVITY',1,'A','s','PAGE') | ck_learning_entry_version_source
        guide without a source             | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary) VALUES (979801,7,'GUIDE',1,'G','s') | ck_learning_entry_version_source
        practice elsewhere                 | UPDATE learning_entry_version SET page=NULL,source='WEB',web_address='https://example.org',revision=nextval('learning_draft_revision_seq') WHERE id=13 | ck_learning_entry_version_source
        page beside a web address          | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,source,web_address,page) VALUES (979801,7,'GUIDE',1,'G','s','WEB','https://example.org','p') | ck_learning_entry_version_source
        published page without words       | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,source,published_at) VALUES (979801,7,'GUIDE',1,'G','s','PAGE',now()) | ck_learning_entry_version_source
        published link without an address  | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,source,published_at) VALUES (979801,7,'GUIDE',1,'G','s','WEB',now()) | ck_learning_entry_version_source
        address without https              | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,source,web_address) VALUES (979801,7,'GUIDE',1,'G','s','WEB','http://example.org') | learning_entry_version_web_address_check
        item of another workspace          | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,source,item_id) VALUES (979801,7,'GUIDE',1,'G','s','ITEM',979822) | fk_learning_entry_version_item
        part of no item                    | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,source,part_type) VALUES (979801,7,'GUIDE',1,'G','s','ITEM','file') | ck_learning_entry_version_place
        name of no part                    | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,source,item_id,part_key) VALUES (979801,7,'GUIDE',1,'G','s','ITEM',979821,'a.md') | ck_learning_entry_version_place
        published text changes             | UPDATE learning_entry_version SET page='Other',revision=nextval('learning_draft_revision_seq') WHERE id=12 | a published version stays as it is
        published place changes            | UPDATE learning_entry_version SET part_key='b.md' WHERE id=18 | a published version stays as it is
        published text goes                | DELETE FROM learning_entry_version WHERE id=12 | a published version stays as it is
        published text gets an author      | UPDATE learning_entry_version SET created_by_id=979805 WHERE id=12 | a published version stays as it is
        save without a revision            | UPDATE learning_entry_version SET page='Other' WHERE id=13 | a save of a draft needs a new revision
        catalog change of a workspace      | INSERT INTO config_audit_event(workspace_id,actor_kind,entity_type,entity_id,action,changed_keys) VALUES (979801,'SYSTEM','LEARNING_CATALOG_ENTRY','testing','CREATED','{}') | ck_config_audit_event_scope
        entry change of no workspace       | INSERT INTO config_audit_event(actor_kind,entity_type,entity_id,action,changed_keys) VALUES ('SYSTEM','LEARNING_ENTRY','1','CREATED','{}') | ck_config_audit_event_scope
        picture of a published text        | INSERT INTO learning_entry_picture(workspace_id,learning_entry_version_id,file_name,svg) VALUES (979801,12,'b.svg','<svg/>') | a published version stays as it is
        picture moves                      | UPDATE learning_entry_picture SET learning_entry_version_id=12 WHERE learning_entry_version_id=13 | a picture stays with its version
        catalog entry without a text       | INSERT INTO learning_catalog_entry(key,type,base) VALUES ('testing','COMPETENCY','{}') | ck_learning_catalog_entry_changed
        place of a practice in the catalog | INSERT INTO learning_catalog_entry(key,type,position) VALUES ('small-change','PRACTICE',1) | ck_learning_catalog_entry_place
        picture name                       | INSERT INTO learning_entry_picture(workspace_id,learning_entry_version_id,file_name,svg) VALUES (979801,13,'../a.svg','<svg/>') | learning_entry_picture_file_name_check
        unknown type in the catalog        | INSERT INTO learning_catalog_entry(key,type,excluded_at) VALUES ('a-lesson','LESSON',now()) | ck_learning_catalog_entry_type
        target of another type             | INSERT INTO learning_link(workspace_id,from_id,from_type,to_id,to_type,position) VALUES (979801,2,'PRACTICE',5,'COMPETENCY',1) | fk_learning_link_to
        helper of another type             | INSERT INTO learning_link(workspace_id,from_id,from_type,to_id,to_type,position) VALUES (979801,5,'ACTIVITY',1,'COMPETENCY',1) | fk_learning_link_from
        helper of another workspace        | INSERT INTO learning_link(workspace_id,from_id,from_type,to_id,to_type,position) VALUES (979801,4,'PRACTICE',1,'COMPETENCY',1) | fk_learning_link_from
        same link twice                    | INSERT INTO learning_link(workspace_id,from_id,from_type,to_id,to_type,position) VALUES (979801,2,'PRACTICE',1,'COMPETENCY',1) | learning_link_pkey
        place before the first             | UPDATE learning_entry SET position=-1 WHERE id=1 | learning_entry_position_check
        unknown state                      | UPDATE learning_entry SET state='HIDDEN' WHERE id=2 | learning_entry_state_check
        number before the first            | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,source) VALUES (979801,7,'GUIDE',0,'G','s','PAGE') | learning_entry_version_number_check
        blank name                         | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,source) VALUES (979801,7,'GUIDE',1,' ','s','PAGE') | learning_entry_version_name_check
        blank end of an activity           | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,done_when) VALUES (979801,6,'ACTIVITY',1,'A','s',' ') | learning_entry_version_done_when_check
        unknown source                     | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,source) VALUES (979801,7,'GUIDE',1,'G','s','FILE') | learning_entry_version_source_check
        name of a part without an end      | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,source,item_id,part_type,part_key) VALUES (979801,7,'GUIDE',1,'G','s','ITEM',979821,'file',repeat('a',1025)) | learning_entry_version_part_key_check
        revision before the first          | INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,number,name,summary,source,revision) VALUES (979801,7,'GUIDE',1,'G','s','PAGE',0) | learning_entry_version_revision_check
        blank picture                      | INSERT INTO learning_entry_picture(workspace_id,learning_entry_version_id,file_name,svg) VALUES (979801,13,'b.svg',' ') | learning_entry_picture_svg_check
        picture of another workspace       | INSERT INTO learning_entry_picture(workspace_id,learning_entry_version_id,file_name,svg) VALUES (979802,13,'b.svg','<svg/>') | fk_learning_entry_picture_version
        short key in the catalog           | INSERT INTO learning_catalog_entry(key,type,excluded_at) VALUES ('ab','PRACTICE',now()) | ck_learning_catalog_entry_key
        text of the catalog as a list      | INSERT INTO learning_catalog_entry(key,type,content) VALUES ('testing','COMPETENCY','[]') | ck_learning_catalog_entry_content
        text of the release as a list      | INSERT INTO learning_catalog_entry(key,type,content,base) VALUES ('testing','COMPETENCY','{}','[]') | ck_learning_catalog_entry_base
        catalog place before the first     | INSERT INTO learning_catalog_entry(key,type,position) VALUES ('testing','COMPETENCY',-1) | ck_learning_catalog_entry_position
        link before the first              | INSERT INTO learning_link(workspace_id,from_id,from_type,to_id,to_type,position) VALUES (979801,5,'LEARNING_OUTCOME',1,'COMPETENCY',-1) | learning_link_position_check
        """)
    void shouldRefuse(String rule, String sql, String refusal) {
        assertThatThrownBy(() -> PracticeDatabase.execute(owner, sql)).as(rule).hasStackTraceContaining(refusal);
    }

    /** A link only goes down the order of the types, so no two entries can help each other. */
    @ParameterizedTest
    @EnumSource(LearningType.class)
    void shouldTakeExactlyTheLinksThatTheServiceTakes(LearningType from) {
        for (var to : LearningType.values()) {
            var sql = """
                INSERT INTO learning_link(workspace_id,from_id,from_type,to_id,to_type,position)
                SELECT f.workspace_id,f.id,f.type,t.id,t.type,9 FROM learning_entry f, learning_entry t
                WHERE f.workspace_id=979801 AND t.workspace_id=979801 AND f.key='a-%s' AND t.key='b-%s'
                """.formatted(name(from), name(to));
            if (from.canHelpWith(to))
                assertThatCode(() -> PracticeDatabase.execute(owner, sql))
                        .as("%s helps with %s", from, to)
                        .doesNotThrowAnyException();
            else
                assertThatThrownBy(() -> PracticeDatabase.execute(owner, sql))
                        .as("%s helps with %s", from, to)
                        .hasStackTraceContaining("ck_learning_link_pair");
        }
    }

    private static String name(LearningType type) {
        return type.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    @Test
    void shouldKeepThePageOfAnExampleWithoutItsPlaceWhenTheItemIsErased() {
        var database = learning();

        PracticeDatabase.execute(database, "DELETE FROM item WHERE id=979821");

        assertThat(PracticeDatabase.column(
                        database,
                        "SELECT concat_ws(' ', name, source, item_id, part_type, part_key) FROM learning_entry_version"
                                + " WHERE id=18"))
                .containsExactly("Our example ITEM");
    }

    @Test
    void shouldSaveAndPublishADraftAndDeleteAnEntryWithEverythingOfIt() {
        var database = learning();

        PracticeDatabase.execute(database, """
            INSERT INTO learning_link(workspace_id,from_id,from_type,to_id,to_type,position)
            VALUES (979801,2,'PRACTICE',3,'COMPETENCY',0);
            INSERT INTO learning_entry_version(id,workspace_id,learning_entry_id,type,source,number,name,summary,page,from_catalog)
            VALUES (14,979801,2,'PRACTICE','PAGE',3,'Small change','Keep it small.','From the catalog',true);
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
            SELECT concat_ws(' ', (SELECT count(*) FROM learning_entry WHERE id=2),
                             (SELECT count(*) FROM learning_entry_version WHERE learning_entry_id=2),
                             (SELECT count(*) FROM learning_entry_picture), (SELECT count(*) FROM learning_link))
            """)).containsExactly("0 0 0 0");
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
            INSERT INTO item(id,workspace_id,kind,submission_id)
            VALUES (979821,979801,'figma.board',979821),(979822,979802,'figma.board',979822);
            INSERT INTO learning_entry(id,workspace_id,type,key,position)
            VALUES (1,979801,'COMPETENCY','testing',0),(2,979801,'PRACTICE','small-change',NULL),
                   (3,979801,'COMPETENCY','review',1),(4,979802,'PRACTICE','small-change',NULL),
                   (5,979801,'LEARNING_OUTCOME','split-a-change',NULL),(6,979801,'ACTIVITY','split-one',NULL),
                   (7,979801,'GUIDE','our-guide',NULL),(8,979801,'EXAMPLE','our-example',NULL);
            ALTER TABLE learning_entry ALTER COLUMN id RESTART WITH 1000;
            INSERT INTO learning_entry(workspace_id,type,key,position)
            SELECT 979801,t,p||'-'||lower(replace(t,'_','-')),CASE t WHEN 'COMPETENCY' THEN 2 END
            FROM unnest(ARRAY['COMPETENCY','LEARNING_OUTCOME','ACTIVITY','PRACTICE','GUIDE','EXAMPLE','CASE']) t,
                 unnest(ARRAY['a','b']) p;
            INSERT INTO learning_entry_version(id,workspace_id,learning_entry_id,type,source,number,name,summary,page,published_at)
            VALUES (12,979801,2,'PRACTICE','PAGE',1,'Small change','Keep it small.','First',now()),
                   (13,979801,2,'PRACTICE','PAGE',2,'Small change','Keep it small.','Draft',NULL);
            INSERT INTO learning_entry_version(id,workspace_id,learning_entry_id,type,source,number,name,summary,item_id,
                                               part_type,part_key,published_at)
            VALUES (18,979801,8,'EXAMPLE','ITEM',1,'Our example','One of ours.',979821,'file','a.md',now());
            INSERT INTO learning_entry_picture(workspace_id,learning_entry_version_id,file_name,svg)
            VALUES (979801,13,'a.svg','<svg/>');
            UPDATE learning_entry SET state='ACTIVE',current_version_id=12 WHERE id=2;
            INSERT INTO learning_link(workspace_id,from_id,from_type,to_id,to_type,position)
            VALUES (979801,2,'PRACTICE',1,'COMPETENCY',0);
            ALTER TABLE learning_entry_version ALTER COLUMN id RESTART WITH 1000
            """);
        return owner;
    }
}
