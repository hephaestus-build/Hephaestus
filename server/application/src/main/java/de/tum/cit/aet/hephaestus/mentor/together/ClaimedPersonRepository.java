package de.tum.cit.aet.hephaestus.mentor.together;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Gives the plan entries of an account that nobody could sign in to, to the person who claimed it. A plan names the two
 * by a text, so each text that has the name changes with it.
 */
interface ClaimedPersonRepository extends Repository<PlanEntry, PlanEntry.Id> {
    String CLAIM = "A claim moves the rows of one account in every workspace";

    /** Every step of a plan takes this lock first, and writes back what it read under it. */
    @WorkspaceAgnostic(CLAIM)
    @NativeQuery("""
            SELECT h.item_id FROM item_news_head h
            WHERE h.item_id IN (SELECT e.item_id FROM feedback_plan e WHERE e.person = :before)
            ORDER BY h.item_id FOR UPDATE
            """)
    List<Long> lockItems(@Param("before") String before);

    @Modifying
    @WorkspaceAgnostic(CLAIM)
    @NativeQuery("""
            UPDATE send_intent i SET
                covers = ARRAY(SELECT replace(x, '|' || :before || '|', '|' || :person || '|')
                    FROM unnest(i.covers) WITH ORDINALITY one(x, place) ORDER BY place),
                depends_on = ARRAY(SELECT CASE
                        WHEN x IN ('briefing:' || :before, 'advice:' || :before)
                            THEN split_part(x, ':', 1) || ':' || :person
                        ELSE replace(x, '|' || :before || '|', '|' || :person || '|') END
                    FROM unnest(i.depends_on) WITH ORDINALITY one(x, place) ORDER BY place)
            WHERE i.item_id IN (SELECT e.item_id FROM feedback_plan e WHERE e.person = :before)
            """)
    void renameInSends(@Param("before") String before, @Param("person") String person);

    @Modifying
    @WorkspaceAgnostic(CLAIM)
    @NativeQuery("""
            UPDATE item_news n SET
                news_id = replace(n.news_id, '|' || :before || '|', '|' || :person || '|'),
                touches = ARRAY(SELECT CASE
                        WHEN x IN ('briefing:' || :before, 'advice:' || :before)
                            THEN split_part(x, ':', 1) || ':' || :person
                        ELSE replace(x, '|' || :before || '|', '|' || :person || '|') END
                    FROM unnest(n.touches) WITH ORDINALITY one(x, place) ORDER BY place)
            WHERE n.item_id IN (SELECT e.item_id FROM feedback_plan e WHERE e.person = :before)
            """)
    void renameInNews(@Param("before") String before, @Param("person") String person);

    /** The person can have an entry for the same problem and place already. It stays, and the other one goes. */
    @Modifying
    @WorkspaceAgnostic(CLAIM)
    @NativeQuery("""
            DELETE FROM feedback_plan e WHERE e.person = :before AND EXISTS (SELECT FROM feedback_plan own
                WHERE (own.item_id, own.problem_id, own.place) = (e.item_id, e.problem_id, e.place)
                    AND own.person = :person)
            """)
    void dropDoubleEntries(@Param("before") String before, @Param("person") String person);

    @Modifying
    @WorkspaceAgnostic(CLAIM)
    @NativeQuery("UPDATE feedback_plan SET person = :person, account_id = :accountId WHERE person = :before")
    void giveEntries(
            @Param("before") String before, @Param("person") String person, @Param("accountId") long accountId);

    /** A session that holds notes about somebody. */
    record Appearance(long workspaceId, String session) {}

    @WorkspaceAgnostic(CLAIM)
    @NativeQuery("DELETE FROM session_person WHERE subject = :before RETURNING workspace_id, session")
    List<Appearance> takeAppearances(@Param("before") String before);
}
