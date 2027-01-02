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

    /** The rows of {@code people}, each a provider user and an account, whose erasure runs or is done. */
    private static String leaving(String people) {
        return """
            SELECT FROM (%s) person LEFT JOIN public.provider_user_view u ON u.id=person.provider_user_id
            LEFT JOIN public.account_view a ON a.account_id=person.account_id
            WHERE a.status IN ('DELETING','DELETED')
              OR public.person_identity_erased(u.server_id,u.provider_user_key,u.provider_team_id)
            """.formatted(people);
    }

    /**
     * Whether an erasure that still runs reaches the answer {@code c}: it is about the person, or a quote of it has their
     * words. The erasure removes both in several steps, so until it ends the answer stays away as a whole.
     */
    public static final String CHECK_LEAVES = leaving("""
        SELECT p.provider_user_id,p.account_id FROM reviews.check_person p
          WHERE p.check_id=c.id AND p.workspace_id=c.workspace_id
        UNION ALL
        SELECT p.provider_user_id,p.account_id FROM reviews.evidence e JOIN reviews.evidence_person p
          ON p.evidence_id=e.id AND p.workspace_id=e.workspace_id
          WHERE e.check_id=c.id AND e.workspace_id=c.workspace_id
        """);
    /** The same for the Finding {@code f}, also when it explains an answer that stays away. */
    public static final String FINDING_LEAVES = """
        SELECT FROM reviews.finding_version a WHERE a.workspace_id=f.workspace_id AND a.finding_id=f.id AND (
          EXISTS (
        """ + leaving("""
        SELECT p.provider_user_id,p.account_id FROM reviews.evidence e JOIN reviews.evidence_person p
          ON p.evidence_id=e.id AND p.workspace_id=e.workspace_id
          WHERE e.finding_version_id=a.id AND e.workspace_id=a.workspace_id
        """) + """
          ) OR EXISTS (SELECT FROM reviews.check_finding l JOIN reviews.review_check c ON c.id=l.check_id
              AND c.workspace_id=l.workspace_id WHERE l.finding_version_id=a.id AND l.workspace_id=a.workspace_id
              AND EXISTS (
        """ + CHECK_LEAVES + ")))";

    private AnswerPeople() {}
}
