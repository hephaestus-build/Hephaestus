package de.tum.cit.aet.hephaestus.agentruns.run;

/** SQL order of ready runs. The queries that compare a run in this order use it under alias {@code r}. */
public final class AgentRunOrder {
    private AgentRunOrder() {}

    /** A draft returns its report-specific sandbox while it waits. Its next attempt joins the other due drafts. */
    public static final String DUE_SINCE =
            "GREATEST(r.available_at, CASE WHEN r.kind = 'DRAFT_REPORT' THEN r.deferred_until END)";

    /** Every {@code :agingSeconds} of waiting raises the band, up to the batch band. */
    public static final String EFFECTIVE_BAND = """
            CASE WHEN r.band = 'INTERACTIVE' THEN 0
                 ELSE GREATEST(1, (CASE r.band WHEN 'BATCH' THEN 1 ELSE 2 END)
                      - FLOOR(EXTRACT(EPOCH FROM (clock_timestamp() -\s""" + DUE_SINCE + """
                      )) / :agingSeconds))
            END
            """;

    /**
     * Within the batch band, which work a run is. Every run that is no review measurement ranks 0 and keeps its order of
     * age. Event reviews rank 1 behind it. A scheduled or backfilled review that aged into the batch band ranks 2, behind
     * fresh work. Every other band ranks all of its runs 0. A person's requested review or trial runs in the interactive
     * band.
     */
    public static final String REVIEW_SOURCE = """
            CASE WHEN r.kind <> 'REVIEW' OR (""" + EFFECTIVE_BAND + """
                 ) <> 1 THEN 0
                 WHEN r.band = 'BATCH' THEN 1
                 ELSE 2
            END
            """;

    /**
     * Event reviews go newest first, by when their job was submitted, which a retry keeps. The work of an older one has
     * more likely moved while it waited, and a newer occasion of its item replaces it before it starts. 0 for every
     * other run, which keeps its order of age.
     */
    public static final String EVENT_FRESHNESS = """
            CASE WHEN r.kind = 'REVIEW' AND r.band = 'BATCH'
                 THEN COALESCE((SELECT -EXTRACT(EPOCH FROM fj.submitted_at) FROM review_job fj
                                 WHERE fj.run_id = r.id AND fj.workspace_id = r.workspace_id), 0)
                 ELSE 0
            END
            """;
}
