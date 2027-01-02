package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Became;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Told;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Update;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import java.util.UUID;

/** What a review says about a Finding, for tests of the plan. Each call is a new version of the Finding. */
public final class PlanUpdates {
    private PlanUpdates() {}

    /** A minor Finding whose words are not there, so it has no place and no name. */
    public static Update said(UUID finding, Told... people) {
        return of(finding, UUID.randomUUID(), Became.SAID, "MINOR", people);
    }

    /**
     * A minor Finding of the item whose statement is stored, as a review does, because the plan reads its places and
     * names there.
     */
    static Update said(long workspace, long item, UUID finding, String statement, Told... people) {
        UUID version = UUID.randomUUID();
        // One statement, because a Finding needs its evidence when the transaction ends.
        PostgreSQLTestContainer.ownerJdbc().update("""
                WITH f AS (
                    INSERT INTO reviews.finding(id,workspace_id,item_id,kind) VALUES (?,?,?,'NEGATIVE')
                    RETURNING id,workspace_id,item_id
                ), v AS (
                    INSERT INTO reviews.finding_version(id,workspace_id,finding_id,kind,number,item_version,state,
                        statement,severity,explanation)
                    SELECT ?,workspace_id,id,'NEGATIVE',1,'A','ACTIVE',?,'MINOR','It matters.' FROM f
                    RETURNING id
                )
                INSERT INTO reviews.evidence(id,workspace_id,finding_version_id,ordinal,kind,is_subject,item_id,version)
                SELECT gen_random_uuid(),f.workspace_id,v.id,0,'LOCATION',true,f.item_id,'A' FROM f,v
                """, finding, workspace, item, version, statement);
        return of(finding, version, Became.SAID, "MINOR", people);
    }

    /** A version that is stored, so that its words can be read. */
    public static Update stored(UUID finding, UUID version, Told... people) {
        return of(finding, version, Became.SAID, "MAJOR", people);
    }

    static Update serious(UUID finding, Told... people) {
        return of(finding, UUID.randomUUID(), Became.SAID, "MAJOR", people);
    }

    /** Something that the person did well. */
    static Update strength(UUID finding, Told... people) {
        return Update.strength(finding, UUID.randomUUID(), List.of(people));
    }

    static Update changed(UUID finding, Told... people) {
        return of(finding, UUID.randomUUID(), Became.CHANGED, "MINOR", people);
    }

    public static Update gone(UUID finding, Became became) {
        return Update.gone(finding, UUID.randomUUID(), became);
    }

    private static Update of(UUID finding, UUID version, Became became, String severity, Told... people) {
        return new Update(finding, version, became, severity, List.of(people));
    }
}
