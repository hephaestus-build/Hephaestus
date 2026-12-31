package de.tum.cit.aet.hephaestus.mentoring.feedback;

/**
 * The quiet-edit lineage of feedback (ADR 0184): the rows that quiet edits join. An edit is an {@code ON_WORK} row whose
 * {@code replaces_id} and {@code composition->>'editOf'} name the same row. A foreign key keeps both in one workspace.
 */
public final class FeedbackLineageSql {
    private FeedbackLineageSql() {}

    /** Opens the subquery of the ids of every revision in the lineages of the ids that the enclosed query selects. */
    public static final String OF = "(" + """
        WITH RECURSIVE seed(id) AS (""";

    /** Closes {@link #OF}. The first walk finds the older revisions, the second one every edit of those. */
    public static final String END = """
        ), older AS (
          SELECT r.id,r.workspace_id,r.replaces_id,
            r.destination='ON_WORK' AND COALESCE(r.composition->>'editOf'=r.replaces_id::text,false) AS quiet
          FROM feedback r WHERE r.id IN(SELECT id FROM seed)
          UNION
          SELECT prior.id,prior.workspace_id,prior.replaces_id,
            prior.destination='ON_WORK' AND COALESCE(prior.composition->>'editOf'=prior.replaces_id::text,false)
          FROM older JOIN feedback prior ON prior.id=older.replaces_id AND prior.workspace_id=older.workspace_id
          WHERE older.quiet),
        lineage AS (
          SELECT id,workspace_id FROM older
          UNION
          SELECT edit.id,edit.workspace_id FROM lineage
            JOIN feedback edit ON edit.replaces_id=lineage.id AND edit.workspace_id=lineage.workspace_id
          WHERE edit.destination='ON_WORK' AND edit.composition->>'editOf'=edit.replaces_id::text)
        SELECT id FROM lineage""" + ")";

    /**
     * Whether retention may delete the whole lineage of the feedback row {@code f}: every revision passed
     * {@code :cutoff}, no copy of one may still be written, and Hephaestus still changes no thread of one.
     */
    static final String EXPIRED = " " + """
        NOT EXISTS(SELECT 1 FROM feedback m WHERE m.workspace_id=f.workspace_id AND m.id IN""" + OF + "SELECT f.id" + END + """
         AND (COALESCE(m.delivered_at,m.created_at) > :cutoff
          OR EXISTS(SELECT 1 FROM feedback_copy c LEFT JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id WHERE c.workspace_id=m.workspace_id AND c.feedback_id=m.id
            AND (""" + FeedbackCopyRepository.UNRESOLVED + """
             OR EXISTS(SELECT 1 FROM feedback_thread_resolution t
               JOIN LATERAL public.thread_receipt(t.workspace_id,t.id) tm ON true WHERE t.workspace_id=c.workspace_id
               AND t.copy_id=c.id AND t.stop_reason IS NULL AND tm.wanted IS DISTINCT FROM tm.seen)))))
        """;
}
