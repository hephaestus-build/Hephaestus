package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

/** Visibility follows the same provider object through quiet edits; the nearest explicit decision wins. */
public final class FeedbackVisibilitySql {
    private FeedbackVisibilitySql() {}
    /** Correlates to the feedback row named f. Ordinary private replacements inherit no visibility decision. */
    public static final String LATEST = """
        WITH RECURSIVE ancestors AS (
          SELECT f.id,f.replaces_id,f.destination,f.composition,0 AS depth
          UNION ALL
          SELECT prior.id,prior.replaces_id,prior.destination,prior.composition,a.depth+1
          FROM ancestors a JOIN feedback prior ON prior.workspace_id=f.workspace_id AND prior.id=a.replaces_id
          WHERE a.destination='ON_WORK' AND a.composition->>'editOf'=a.replaces_id::text)
        SELECT d.* FROM ancestors a JOIN feedback_decision d ON d.workspace_id=f.workspace_id AND d.feedback_id=a.id
        WHERE d.action IN ('WITHDRAW','RESTORE') ORDER BY a.depth,d.decided_at DESC,d.id::text DESC LIMIT 1
        """;

    /**
     * The date of the oldest revision of f's quiet-edit lineage, walked as {@link #LATEST} walks it (ADR 0184 rule 5).
     * Correlates to the feedback row named f. A lineage closes to quiet edits once this date passes the retention cutoff.
     * A revision whose predecessor was deleted, by retention or by an erasure, keeps {@code editOf} but loses
     * {@code replaces_id}. Its lineage start is then unknown, so it is minus infinity and the lineage counts as closed.
     */
    public static final String LINEAGE_START = """
        WITH RECURSIVE ancestors AS (
          SELECT f.replaces_id,f.destination,f.composition,COALESCE(f.delivered_at,f.created_at) AS dated
          UNION ALL
          SELECT prior.replaces_id,prior.destination,prior.composition,COALESCE(prior.delivered_at,prior.created_at)
          FROM ancestors a JOIN feedback prior ON prior.workspace_id=f.workspace_id AND prior.id=a.replaces_id
          WHERE a.destination='ON_WORK' AND a.composition->>'editOf'=a.replaces_id::text)
        SELECT CASE WHEN bool_or(destination='ON_WORK' AND composition->>'editOf' IS NOT NULL AND replaces_id IS NULL)
          THEN CAST('-infinity' AS timestamptz) ELSE MIN(dated) END FROM ancestors
        """;
}
