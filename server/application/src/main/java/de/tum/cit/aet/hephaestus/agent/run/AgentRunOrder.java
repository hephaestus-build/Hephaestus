package de.tum.cit.aet.hephaestus.agent.run;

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
}
