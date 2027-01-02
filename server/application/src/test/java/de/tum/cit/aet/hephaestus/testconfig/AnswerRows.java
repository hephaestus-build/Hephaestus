package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyBypass;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Outcome;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The answer of a review to one question of its own Workflow, and the Finding that explains it, as an admission
 * stores them. Both cite one part of the item. The caller holds a transaction.
 */
public final class AnswerRows {
    private AnswerRows() {}

    /**
     * @param version the id of the version of the Finding
     * @param people the accounts that the answer is about. Empty when it is about the work
     */
    public record Said(
            UUID answer,
            UUID finding,
            UUID version,
            List<Long> people,
            Outcome outcome,
            List<LearningEntries.Entry> practices) {
        public Said(UUID answer, UUID finding, UUID version, List<Long> people) {
            this(answer, finding, version, people, Outcome.NOT_MET, List.of());
        }

        public Said {
            if (outcome != Outcome.MET && outcome != Outcome.NOT_MET)
                throw new IllegalArgumentException("Expected a yes or no answer.");
            practices = List.copyOf(practices);
            people = List.copyOf(people);
        }
    }

    /** @param words what the answer, the Finding and both quotes say */
    public static void store(
            JdbcClient jdbc,
            long workspace,
            UUID review,
            long item,
            String version,
            Said said,
            String partType,
            String part,
            String words,
            Instant at) {
        // The rows open only for their workspace. The caller may write for another one next.
        String before = bind(jdbc, Long.toString(workspace));
        String workflow = "asks-" + said.answer();
        jdbc.sql("""
                INSERT INTO workflow_head(workspace_id,workflow_key,setting_revision) VALUES (:ws,:workflow,1)
                """).param("ws", workspace).param("workflow", workflow).update();
        long workflowVersion = jdbc.sql("""
                INSERT INTO workflow_version(workspace_id,workflow_key,version,digest,files,created_at)
                VALUES (:ws,:workflow,1,repeat('a',64),'{"criteria.json":"{}"}',now()) RETURNING id
                """)
                .param("ws", workspace)
                .param("workflow", workflow)
                .query(Long.class)
                .single();
        long criterion = jdbc.sql("""
                INSERT INTO reviews.criterion(workspace_id,workflow_key,answer_form) VALUES (:ws,:workflow,'DECISION')
                RETURNING id
                """)
                .param("ws", workspace)
                .param("workflow", workflow)
                .query(Long.class)
                .single();
        long question = jdbc.sql("""
                INSERT INTO reviews.criterion_version(workspace_id,criterion_id,number,question,expectation,instructions)
                VALUES (:ws,:criterion,1,'Does the board say who does what?','Each task names a person.','Read each note.')
                RETURNING id
                """)
                .param("ws", workspace)
                .param("criterion", criterion)
                .query(Long.class)
                .single();
        jdbc.sql("""
                INSERT INTO reviews.answer_option(workspace_id,criterion_version_id,key,position,label,description,
                    interpretation)
                VALUES (:ws,:question,'met',0,'Yes','Each task names a person.','MET'),
                    (:ws,:question,'not_met',1,'No','A task names nobody.','NOT_MET')
                """).param("ws", workspace).param("question", question).update();
        jdbc.sql("""
                INSERT INTO reviews.workflow_version_criterion(workspace_id,workflow_version_id,workflow_key,key,
                    criterion_version_id,criterion_id,position)
                VALUES (:ws,:version,:workflow,'who-does-what',:question,:criterion,0)
                """)
                .param("ws", workspace)
                .param("version", workflowVersion)
                .param("workflow", workflow)
                .param("question", question)
                .param("criterion", criterion)
                .update();
        jdbc.sql("""
                INSERT INTO reviews.review_coverage(workspace_id,review_id,criterion_id,item_id,criterion_version_id,
                    workflow_version_id,item_version,complete)
                VALUES (:ws,:review,:criterion,:item,:question,:workflowVersion,:version,true)
                """)
                .param("ws", workspace)
                .param("review", review)
                .param("criterion", criterion)
                .param("item", item)
                .param("question", question)
                .param("workflowVersion", workflowVersion)
                .param("version", version)
                .update();
        jdbc.sql("""
                INSERT INTO reviews.review_check(id,workspace_id,review_id,criterion_id,criterion_version_id,item_id,
                    item_version,answer_form,status,option_key,explanation,occurred_at,recorded_at)
                VALUES (:id,:ws,:review,:criterion,:question,:item,:version,'DECISION','ANSWERED',:option,:words,:at,:at)
                """)
                .param("option", said.outcome() == Outcome.MET ? "met" : "not_met")
                .param("id", said.answer())
                .param("ws", workspace)
                .param("review", review)
                .param("criterion", criterion)
                .param("question", question)
                .param("item", item)
                .param("version", version)
                .param("words", words)
                .param("at", Timestamp.from(at))
                .update();
        jdbc.sql("INSERT INTO reviews.finding(id,workspace_id,item_id,kind) VALUES (:id,:ws,:item,:kind)"
                        + " ON CONFLICT (id) DO NOTHING")
                .param("kind", said.outcome() == Outcome.MET ? "POSITIVE" : "NEGATIVE")
                .param("id", said.finding())
                .param("ws", workspace)
                .param("item", item)
                .update();
        jdbc.sql("""
                INSERT INTO reviews.finding_version(id,workspace_id,finding_id,kind,number,review_id,item_version,state,
                    statement,severity,explanation,recorded_at)
                VALUES (:id,:ws,:finding,:kind,(SELECT coalesce(max(number),0)+1 FROM reviews.finding_version
                        WHERE workspace_id=:ws AND finding_id=:finding),:review,:version,'ACTIVE',:words,CASE WHEN :kind='NEGATIVE' THEN 'MAJOR' END,:words,:at)
                """)
                .param("kind", said.outcome() == Outcome.MET ? "POSITIVE" : "NEGATIVE")
                .param("id", said.version())
                .param("ws", workspace)
                .param("finding", said.finding())
                .param("review", review)
                .param("version", version)
                .param("words", words)
                .param("at", Timestamp.from(at))
                .update();
        for (var entry : said.practices()) {
            jdbc.sql("""
                    INSERT INTO reviews.criterion_learning(workspace_id,criterion_version_id,learning_entry_id,learning_entry_version_id)
                    VALUES (:ws,:question,:entry,:version)
                    """)
                    .param("ws", workspace)
                    .param("question", question)
                    .param("entry", entry.id())
                    .param("version", entry.versionId())
                    .update();
            jdbc.sql("""
                    INSERT INTO reviews.finding_learning(workspace_id,finding_version_id,learning_entry_id,learning_entry_version_id)
                    VALUES (:ws,:finding,:entry,:version)
                    """)
                    .param("ws", workspace)
                    .param("finding", said.version())
                    .param("entry", entry.id())
                    .param("version", entry.versionId())
                    .update();
        }
        jdbc.sql("""
                INSERT INTO reviews.evidence(id,workspace_id,check_id,finding_version_id,ordinal,kind,is_subject,item_id,
                    version,part_type,part_key,quote,quoted,connection_id)
                VALUES (gen_random_uuid(),:ws,:answer,NULL,0,'LOCATION',false,:item,:version,:partType,:part,:words,true,
                    public.acting_connection(:ws,:item)),
                    (gen_random_uuid(),:ws,NULL,:finding,0,'LOCATION',true,:item,:version,:partType,:part,:words,true,
                    public.acting_connection(:ws,:item))
                """)
                .param("ws", workspace)
                .param("answer", said.answer())
                .param("finding", said.version())
                .param("item", item)
                .param("version", version)
                .param("partType", partType)
                .param("part", part)
                .param("words", words)
                .update();
        jdbc.sql(
                        "INSERT INTO reviews.check_finding(workspace_id,check_id,finding_version_id) VALUES (:ws,:answer,:finding)")
                .param("ws", workspace)
                .param("answer", said.answer())
                .param("finding", said.version())
                .update();
        for (long person : said.people())
            jdbc.sql("INSERT INTO reviews.check_person(workspace_id,check_id,account_id) VALUES (:ws,:answer,:person)")
                    .param("ws", workspace)
                    .param("answer", said.answer())
                    .param("person", person)
                    .update();
        // The check of a Finding waits for the end of the transaction, where the workspace is no longer bound.
        try (var _ = TenancyBypass.open("a fixture statement that names no table")) {
            jdbc.sql("SET CONSTRAINTS reviews.finding_version_supported IMMEDIATE")
                    .update();
            jdbc.sql("SET CONSTRAINTS reviews.finding_version_supported DEFERRED")
                    .update();
        }
        bind(jdbc, before);
    }

    /** The people whose words the review copied from the item wrote what this version quotes. */
    public static void quotesWriters(JdbcClient jdbc, long workspace, UUID review, long practice, UUID version) {
        jdbc.sql("""
                INSERT INTO reviews.evidence_person(workspace_id,evidence_id,provider_user_id)
                SELECT DISTINCT e.workspace_id,e.id,u.id FROM reviews.evidence e
                JOIN public.review_item_copied_identity c ON c.workspace_id=e.workspace_id AND c.review_id=:review
                  AND c.practice_id=:practice AND c.item_id=e.item_id AND NOT c.only_named
                JOIN public.provider_user u ON u.server_id=c.server_id AND u.provider_user_key=c.subject
                WHERE e.workspace_id=:ws AND e.finding_version_id=:version
                """)
                .param("ws", workspace)
                .param("review", review)
                .param("practice", practice)
                .param("version", version)
                .update();
    }

    /** Runs the statements with the rows of this workspace open, and then opens what was open before. */
    public static void inWorkspace(JdbcClient jdbc, long workspace, Runnable statements) {
        String before = bind(jdbc, Long.toString(workspace));
        statements.run();
        bind(jdbc, before);
    }

    private static String bind(JdbcClient jdbc, String workspace) {
        String before = jdbc.sql("SELECT coalesce(current_setting('hephaestus.owner_workspace', true), '')")
                .query(String.class)
                .single();
        jdbc.sql("SELECT set_config('hephaestus.owner_workspace', :ws, true)")
                .param("ws", workspace)
                .query(String.class)
                .single();
        return before;
    }
}
