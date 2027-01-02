package de.tum.cit.aet.hephaestus.reviews.checks;

/** The parts of a statement that find the people of an answer or a Finding, for each repository that reads them. */
public final class AnswerPeople {
    /** The account {@code who} of the person {@code p} of an answer. It can be one that nobody claimed yet. */
    public static final String ACCOUNT = """
         JOIN LATERAL (
          SELECT p.account_id WHERE p.account_id IS NOT NULL
          UNION ALL
          SELECT i.account_id FROM public.provider_user_view u JOIN public.standing_link_view i ON i.server_id=u.server_id
            AND i.provider_user_key=u.provider_user_key AND i.provider_team_id=u.provider_team_id
            WHERE u.id=p.provider_user_id) who ON true
        """;

    /**
     * Whether an erasure that still runs reaches the answer {@code c}: it is about the person, or a quote of it has their
     * words. The erasure removes both in several steps, so until it ends the answer stays away as a whole.
     */
    public static final String CHECK_LEAVES = """
        SELECT FROM reviews.leaving_words gone WHERE gone.workspace_id=c.workspace_id AND gone.check_id=c.id
        """;
    /** The same for the Finding {@code f}, also when it explains an answer that stays away. */
    public static final String FINDING_LEAVES = """
        SELECT FROM reviews.leaving_finding gone WHERE gone.workspace_id=f.workspace_id AND gone.finding_id=f.id
        """;

    private AnswerPeople() {}
}
