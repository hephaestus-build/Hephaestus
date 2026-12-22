package de.tum.cit.aet.hephaestus.work.outline.domain;

/** Match an empty or exact person team key after binding the Outline provider instance. */
public final class OutlineTeamPredicate {

    private static final String MATCH = " IN ('', ";
    public static final String SQL_MATCH = MATCH + "c.provider_team_id)";
    public static final String JPQL_MATCH = MATCH + "c.config.teamId)";

    private OutlineTeamPredicate() {}
}
