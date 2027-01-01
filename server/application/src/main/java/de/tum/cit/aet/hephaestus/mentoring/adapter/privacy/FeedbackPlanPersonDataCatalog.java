package de.tum.cit.aet.hephaestus.mentoring.adapter.privacy;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.SendPlaces;
import de.tum.cit.aet.hephaestus.mentoring.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.together.SessionSubject;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Where the feedback plan of an item names the person: as somebody to tell, and as the owner of Hephaestus that wrote,
 * read or ended there. The plan names a person by their account ID, or by {@code tool:<account ID>} while they cannot
 * sign in, and a personal session by its address. Such a text has no foreign key, so the deletion of the account does not take it.
 *
 * <p>The rows open only to their workspace, and a request spans workspaces while its account is bound. So it reaches
 * them through {@code person_plan_rows} and {@code erase_person_plan_rows}, which compare the bound account. These
 * functions also say which rows name a person.
 *
 * <p>A send that changes after the preview needs a new confirmation. Other stores erase their current rows.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({
    "feedback_plan",
    "send_intent",
    "item_news",
    "person_quiet",
    "agreed_moment",
    "send_pass",
    "session_item_read",
    "feedback_plan_ended_session",
    "session_person"
})
@ErasesColumns({
    "feedback_plan.account_id",
    "person_quiet.account_id",
    "agreed_moment.account_id",
    "send_intent.settled_by",
    "send_pass.sender",
    "session_person.subject"
})
public class FeedbackPlanPersonDataCatalog implements PersonDataCatalog.ConversationStores {
    private static final String SESSION_PERSON = "session_person";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ApplicationEventPublisher events;
    private final SendPlaces places;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new Rows(
                        "feedback_plan",
                        "item_id,problem_id,person,place",
                        "item_id,workspace_id,problem_id,finding_id,person,place,state,receipt,delivered_at,page_read_at,owes,took_back,unsure,elsewhere,"
                                + "reason,because"),
                new Sends(),
                new Rows("item_news", "item_id,n", "item_id,workspace_id,n,what"),
                new Rows("person_quiet", "workspace_id,account_id", "workspace_id,due_at"),
                new Rows("agreed_moment", "workspace_id,id", "workspace_id,item_id,destination,due_at,selector"),
                new Rows("send_pass", "item_id,sender", "item_id,workspace_id,n"),
                new Rows("session_item_read", "item_id,session", "item_id,workspace_id,n"),
                new Rows("feedback_plan_ended_session", "item_id,session", "item_id,workspace_id"),
                new Rows(SESSION_PERSON, "workspace_id,session,subject", "workspace_id"));
    }

    /** The rows of one table that name the person. */
    private class Rows implements PersonDataCatalog.Store {
        private final String table;
        private final List<String> keys;
        private final List<String> exported;

        Rows(String table, String keys, String exported) {
            this.table = table;
            this.keys = List.of(keys.split(","));
            this.exported = List.of(exported.split(","));
        }

        @Override
        public String store() {
            return table;
        }

        @Override
        public boolean selectionMustStayUnchanged() {
            return false;
        }

        @Override
        public PersonDataSelection select(PersonScope scope) {
            return new PersonDataSelection(
                    rows("person_plan_rows", scope).stream().map(this::key).toList());
        }

        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
            if (selection.rows().isEmpty()) return List.of();
            var selected = new HashSet<>();
            selection.rows().forEach(row -> selected.add(identity(row)));
            return rows("person_plan_rows", frozenScope).stream()
                    .filter(row -> selected.contains(identity(key(row))))
                    .map(this::shown)
                    .toList();
        }

        /** Takes the person out of every row, also out of one that came after the admission. */
        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            var gone = rows("erase_person_plan_rows", frozenScope);
            if (table.equals(SESSION_PERSON)) gone.forEach(row -> tell(row, frozenScope));
            if (selectionMustStayUnchanged()) {
                var known = new HashSet<>(selection.rows());
                // The function holds the item locks until commit. Roll back if a send settled after the last selection.
                if (gone.stream().map(this::key).anyMatch(row -> !known.contains(row))) {
                    throw new PersonDataSelectionIncomplete("A send changed after the erasure was confirmed.");
                }
            }
            return gone.size();
        }

        private List<JsonNode> rows(String function, PersonScope scope) {
            // Without an account no plan names the person.
            if (scope.accountId() == null) return List.of();
            return jdbc.query(
                    "SELECT r::text FROM public." + function + "(:table) r ORDER BY r::text",
                    Map.of("table", table),
                    (row, _) -> mapper.readTree(Objects.requireNonNull(row.getString(1))));
        }

        PersonDataSelection.RowKey key(JsonNode row) {
            var values = new LinkedHashMap<String, String>();
            keys.forEach(key -> values.put(key, row.required(key).asString()));
            return new PersonDataSelection.RowKey(values);
        }

        /** The columns of a selected row that never change. */
        Map<String, String> identity(PersonDataSelection.RowKey row) {
            return row.columns();
        }

        private JsonNode shown(JsonNode row) {
            ObjectNode shown = mapper.createObjectNode();
            exported.forEach(column -> shown.set(column, row.required(column)));
            return shown;
        }
    }

    /**
     * The sends. What a send wrote stays in the tool, so the request lists its place. A person who only said whether a text
     * was sent gets the row in their export and loses their name in it. The text is about others, so it is not listed.
     */
    private final class Sends extends Rows {
        Sends() {
            super(
                    "send_intent",
                    "workspace_id,item_id,intent_key,only_settled",
                    "item_id,workspace_id,intent_key,kind,state,reason,receipt,settled_at");
        }

        @Override
        public boolean selectionMustStayUnchanged() {
            return true;
        }

        /** Keep the delivery facts the administrator saw, including an attempt without a receipt. */
        @Override
        PersonDataSelection.RowKey key(JsonNode row) {
            var values = new LinkedHashMap<>(super.key(row).columns());
            if (!row.required("only_settled").asBoolean()) {
                values.put("state", row.required("state").asString());
                values.put("kind", row.required("kind").asString());
                if (row.hasNonNull("receipt"))
                    values.put("receipt", row.required("receipt").asString());
            }
            return new PersonDataSelection.RowKey(values);
        }

        /** A claim after the selection can add the person to a send that they only settled. */
        @Override
        Map<String, String> identity(PersonDataSelection.RowKey row) {
            var identity = new LinkedHashMap<>(row.columns());
            identity.keySet().removeAll(List.of("only_settled", "state", "kind", "receipt"));
            return identity;
        }

        @Override
        public List<ExternalDelivery> externalDeliveries(PersonDataSelection selection) {
            // Resume appends the new selection to the frozen one. Read the last state of each send.
            var latest = new LinkedHashMap<Map<String, String>, Map<String, String>>();
            selection.rows().forEach(row -> latest.put(identity(row), row.columns()));
            var deliveries = new LinkedHashSet<ExternalDelivery>();
            boolean pending = false;
            for (var row : latest.values()) {
                if (Boolean.parseBoolean(row.get("only_settled"))) continue;
                var kind = Intent.Kind.valueOf(Objects.requireNonNull(row.get("kind")));
                var state = Intent.State.valueOf(Objects.requireNonNull(row.get("state")));
                if (kind == Intent.Kind.TELL && state == Intent.State.ATTEMPTING) pending = true;
                places.of(
                                Long.parseLong(Objects.requireNonNull(row.get("workspace_id"))),
                                Long.parseLong(Objects.requireNonNull(row.get("item_id"))),
                                Objects.requireNonNull(row.get("intent_key")),
                                kind,
                                state,
                                row.get("receipt"))
                        .ifPresent(deliveries::add);
            }
            if (pending)
                throw new PersonDataCopyUnresolved(
                        "A comment is still being sent. Wait for the result, then resume erasure.",
                        List.copyOf(deliveries));
            return List.copyOf(deliveries);
        }
    }

    /**
     * After the row is gone nothing else knows that the session holds notes about the person, so it hears of the
     * erasure from an event of the same transaction. The person's personal session hears nothing: it ends as a whole.
     */
    private void tell(JsonNode gone, PersonScope scope) {
        long workspaceId = gone.path("workspace_id").asLong();
        String session = gone.path("session").asString();
        if (session.equals("personal:" + workspaceId + "/" + scope.accountId())) return;
        events.publishEvent(
                SessionSubject.erased(workspaceId, session, gone.path("subject").asString()));
    }
}
