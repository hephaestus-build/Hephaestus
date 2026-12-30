package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.together.SessionSubject;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Where the feedback plan of an item names the person: as somebody to tell, and as the owner of the Mentor that wrote,
 * read or ended there. The plan names a person by their account ID, or by {@code tool:<account ID>} while they cannot
 * sign in, and a Mentor by its address. Such a text has no foreign key, so the deletion of the account does not take it.
 *
 * <p>All stores are live: the sessions of an item write until the erasure stops them.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({
    "feedback_plan",
    "send_intent",
    "item_news",
    "feedback_plan_advice",
    "person_quiet",
    "send_pass",
    "session_item_read",
    "feedback_plan_ended_session",
    "session_person"
})
@ErasesColumns({
    "feedback_plan.account_id",
    "feedback_plan_advice.account_id",
    "person_quiet.account_id",
    "send_pass.sender",
    "session_person.subject"
})
public class FeedbackPlanPersonDataCatalog implements PersonDataCatalog.MentorStores {
    private static final String PERSON = "CAST(:account AS text), 'tool:' || CAST(:account AS text)";
    private static final String MENTOR = "'mentor:' || t.workspace_id || '/' || CAST(:account AS text)";

    /** Whether the plan key, the news or the ground {@code x} names the person. */
    private static final String X_NAMES_THE_PERSON = "(split_part(x, '|', 2) IN (" + PERSON + ")"
            + " OR (split_part(x, ':', 1) IN ('briefing', 'advice') AND substr(x, strpos(x, ':') + 1) IN (" + PERSON
            + ")))";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ApplicationEventPublisher events;

    private static String anyNamesThePerson(String texts) {
        return "EXISTS (SELECT FROM unnest(" + texts + ") x WHERE " + X_NAMES_THE_PERSON + ")";
    }

    private static String othersOf(String texts) {
        return "ARRAY(SELECT x FROM unnest(" + texts + ") WITH ORDINALITY one(x, place) WHERE NOT " + X_NAMES_THE_PERSON
                + " ORDER BY place)";
    }

    @Override
    public List<PersonDataContributor> contributors() {
        String own = "t.person IN (" + PERSON + ")";
        String sent = "t.by_session = " + MENTOR;
        // News that is only about the person. Other news can name somebody else too, and keeps that.
        String ownNews = "(t.by_session = " + MENTOR + " OR t.news_id = 'ended:' || " + MENTOR
                + " OR starts_with(t.what, CAST(:account AS text) || ' wants quiet ')"
                + " OR split_part(t.news_id, '|', 2) IN (" + PERSON + "))";
        return List.of(
                new OnItems(
                        "feedback_plan",
                        own,
                        "item_id,workspace_id,problem_id,person,place,state,receipt,owes,took_back,unsure,elsewhere,"
                                + "reason,because",
                        "item_id,problem_id,person,place",
                        List.of(
                                // A problem that only the person was to be told goes with its entries.
                                "DELETE FROM feedback_plan_problem p WHERE EXISTS (SELECT FROM feedback_plan t"
                                        + " WHERE t.item_id = p.item_id AND t.problem_id = p.problem_id AND " + own
                                        + ") AND NOT EXISTS (SELECT FROM feedback_plan t WHERE t.item_id = p.item_id"
                                        + " AND t.problem_id = p.problem_id AND NOT " + own + ")",
                                "DELETE FROM feedback_plan t WHERE " + own)),
                new OnItems(
                        "send_intent",
                        "(" + sent + " OR " + anyNamesThePerson("t.covers || t.depends_on") + ")",
                        "item_id,workspace_id,intent_key,kind,state,reason,receipt",
                        "item_id,intent_key",
                        List.of(
                                // A send that only told the person goes. One that also told others keeps them.
                                "DELETE FROM send_intent t WHERE " + sent + " OR (" + anyNamesThePerson("t.covers")
                                        + " AND cardinality(" + othersOf("t.covers") + ") = 0)",
                                "UPDATE send_intent t SET covers = " + othersOf("t.covers") + ", depends_on = "
                                        + othersOf("t.depends_on") + " WHERE "
                                        + anyNamesThePerson("t.covers || t.depends_on"))),
                new OnItems(
                        "item_news",
                        "(" + ownNews + " OR " + anyNamesThePerson("t.touches") + ")",
                        "item_id,workspace_id,n,what",
                        "item_id,n",
                        List.of(
                                "DELETE FROM item_news t WHERE " + ownNews,
                                "UPDATE item_news t SET touches = " + othersOf("t.touches") + " WHERE "
                                        + anyNamesThePerson("t.touches"))),
                live(
                        "feedback_plan_advice",
                        "t.account_id = :account",
                        "item_id,workspace_id,kind,text,until",
                        "item_id,account_id"),
                live("person_quiet", "t.account_id = :account", "workspace_id,quiet_until", "workspace_id,account_id"),
                live("send_pass", "t.sender = " + MENTOR, "item_id,workspace_id,n", "item_id,sender"),
                live("session_item_read", "t.session = " + MENTOR, "item_id,workspace_id,n", "item_id,session"),
                live("feedback_plan_ended_session", "t.session = " + MENTOR, "item_id,workspace_id", "item_id,session"),
                new Appearances());
    }

    private PersonDataContributor live(String table, String predicate, String columns, String keys) {
        return new LiveJdbcPersonDataStore(jdbc, mapper, table, table, predicate, columns, keys, "");
    }

    /**
     * Which sessions hold notes about the person, and about whom the person's own Mentor holds notes. After the rows are
     * gone nothing else knows those sessions, so each hears of the erasure from an event of the same transaction. The
     * person's own Mentor hears nothing: it ends as a whole.
     */
    private final class Appearances extends LiveJdbcPersonDataStore {
        private static final String TABLE = "session_person";
        private static final String ROWS = "(t.subject IN (" + PERSON + ") OR t.session = " + MENTOR + ")";

        Appearances() {
            super(jdbc, mapper, TABLE, TABLE, ROWS, "workspace_id", "workspace_id,session,subject", "");
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            var gone = jdbc.query(
                    "DELETE FROM session_person t WHERE " + ROWS + " RETURNING t.workspace_id, t.session, t.subject, "
                            + MENTOR + " AS own",
                    parameters(frozenScope, mapper),
                    (row, _) -> new Gone(
                            row.getLong("workspace_id"),
                            row.getString("session"),
                            row.getString("subject"),
                            row.getString("own")));
            gone.stream()
                    .filter(one -> !one.session().equals(one.own()))
                    .map(one -> SessionSubject.erased(one.workspaceId(), one.session(), one.subject()))
                    .forEach(events::publishEvent);
            return gone.size();
        }
    }

    private record Gone(long workspaceId, String session, String subject, String own) {}

    /**
     * Rows that a step of an item's plan reads and writes back whole. The erasure therefore first takes the lock of each
     * step, the item's number, in the order of the items.
     */
    private final class OnItems extends LiveJdbcPersonDataStore {
        private final String items;
        private final List<String> statements;

        OnItems(String table, String predicate, String columns, String keys, List<String> statements) {
            super(jdbc, mapper, table, table, predicate, columns, keys, "");
            this.items = "SELECT h.item_id FROM item_news_head h WHERE h.item_id IN (SELECT t.item_id FROM " + table
                    + " t WHERE " + predicate + ") ORDER BY h.item_id FOR UPDATE";
            this.statements = statements;
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            var person = parameters(frozenScope, mapper);
            jdbc.queryForList(items, person, Long.class);
            int found = select(frozenScope).rows().size();
            statements.forEach(statement -> jdbc.update(statement, person));
            return found;
        }
    }
}
