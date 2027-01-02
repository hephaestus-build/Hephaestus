package de.tum.cit.aet.hephaestus.reviews.checks;

import org.springframework.modulith.NamedInterface;

/** Which Findings staff can read as feedback on the work. */
@NamedInterface(name = "check", propagate = false)
public final class SharedFeedback {
    /**
     * Native SQL after the version {@code v} of {@code finding_version_view}. It joins the review {@code r} that said the
     * version and keeps only what a shared review of the work said. This is enough for counts. A list or a page also
     * needs {@code NOT v.leaving}.
     */
    public static final String SHARED = """
         JOIN public.review_subject r ON r.workspace_id=v.workspace_id AND r.id=v.said_review_id AND r.item_id=v.item_id
          AND r.kind='ITEM' AND r.audience='OPERATIONAL'
        """;

    private SharedFeedback() {}
}
