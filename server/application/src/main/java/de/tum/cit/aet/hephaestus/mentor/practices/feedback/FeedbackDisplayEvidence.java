package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

/** The original basis governs delivery. These ordinals only omit evidence from the developer's view. */
public final class FeedbackDisplayEvidence {
    static final String OMITTED = "omittedEvidenceOrdinals";

    /** A communicated basis edge, for queries with feedback alias f and basis alias b. */
    public static final String COMMUNICATED =
            "NOT COALESCE(jsonb_exists(f.composition -> '" + OMITTED + "', CAST(b.ordinal AS text)), false)";

    private FeedbackDisplayEvidence() {}

    public static boolean excludes(Feedback feedback, int ordinal) {
        String key = Integer.toString(ordinal);
        for (var omitted : feedback.getComposition().path(OMITTED)) if (key.equals(omitted.asString())) return true;
        return false;
    }
}
