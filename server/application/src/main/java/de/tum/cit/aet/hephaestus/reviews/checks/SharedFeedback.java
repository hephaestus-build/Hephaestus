package de.tum.cit.aet.hephaestus.reviews.checks;

import org.springframework.modulith.NamedInterface;

/**
 * The Findings that a comment on the work told, for the reads of staff. Native SQL from {@code FROM} on, with the
 * parameter {@code ws}: the version {@code v} that was told, its Finding {@code f}, the review {@code r} that said it
 * and the delivery {@code p}. What a person decided has no review: it belongs to the one that said the version before.
 */
@NamedInterface(name = "check", propagate = false)
public final class SharedFeedback {
    /** For counts. A list or a page takes {@link #READABLE}. */
    public static final String TOLD = """
        FROM reviews.finding_version v
        JOIN reviews.finding f ON f.workspace_id=v.workspace_id AND f.id=v.finding_id
        JOIN LATERAL (SELECT b.review_id FROM reviews.finding_version b
          WHERE b.workspace_id=v.workspace_id AND b.finding_id=v.finding_id AND b.number<=v.number
            AND b.review_id IS NOT NULL ORDER BY b.number DESC LIMIT 1) said ON true
        JOIN public.review r ON r.workspace_id=v.workspace_id AND r.id=said.review_id AND r.item_id=f.item_id
        JOIN public.feedback_delivery p ON p.workspace_id=v.workspace_id AND p.finding_version_id=v.id
          AND p.item_id=f.item_id AND p.problem_id=f.id
        WHERE v.workspace_id=:ws AND r.kind='ITEM' AND r.audience='OPERATIONAL' AND p.place='WORK' AND p.state='SAID'
          AND p.receipt IS NOT NULL AND p.delivered_at IS NOT NULL
        """;

    /** Without a Finding whose words an erasure still removes. */
    public static final String READABLE = TOLD + " AND NOT EXISTS (" + AnswerPeople.FINDING_LEAVES + ")";

    private SharedFeedback() {}
}
