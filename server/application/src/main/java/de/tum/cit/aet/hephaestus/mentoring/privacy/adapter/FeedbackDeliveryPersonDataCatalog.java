package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import de.tum.cit.aet.hephaestus.context.evidence.ShownWork;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.SendPlaces;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionSubject;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStillRemoving;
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
import org.springframework.transaction.support.TransactionTemplate;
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
 * <p>A send that changes after the preview needs a new preview. Other stores erase their current rows.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
@ErasesColumns({
    "feedback_delivery.account_id",
    "person_quiet.account_id",
    "send_intent.settled_by",
    "send_intent.writer_keys",
    "send_intent.writer_account_ids",
    "send_pass.sender",
    "session_person.subject"
})
public class FeedbackDeliveryPersonDataCatalog implements PersonDataCatalog.ConversationStores {
    private static final PersonRows.Functions FUNCTIONS =
            new PersonRows.Functions("person_plan_rows", "erase_person_plan_rows");
    private static final String SESSION_PERSON = "session_person";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ApplicationEventPublisher events;
    private final SendPlaces places;
    private final ShownWork shown;
    private final OwnerScope owners;
    private final TransactionTemplate transactions;

    @Override
    public List<PersonDataCatalog.Store> contributors() {
        return List.of(
                new PersonRows(
                        jdbc,
                        mapper,
                        FUNCTIONS,
                        "feedback_delivery",
                        "item_id,problem_id,person,place",
                        "item_id,workspace_id,problem_id,finding_id,finding_version_id,person,place,state,receipt,delivered_at,owes,took_back,unsure,elsewhere,"
                                + "reason,because"),
                new Sends(),
                new RestingComments(jdbc, mapper, events, places, shown, owners, transactions),
                new PersonRows(jdbc, mapper, FUNCTIONS, "item_news", "item_id,n", "item_id,workspace_id,n,what"),
                new PersonRows(
                        jdbc, mapper, FUNCTIONS, "person_quiet", "workspace_id,account_id", "workspace_id,due_at"),
                new PersonRows(jdbc, mapper, FUNCTIONS, "send_pass", "item_id,sender", "item_id,workspace_id,n"),
                new PersonRows(
                        jdbc, mapper, FUNCTIONS, "session_item_read", "item_id,session", "item_id,workspace_id,n"),
                new PersonRows(
                        jdbc,
                        mapper,
                        FUNCTIONS,
                        "feedback_delivery_ended_session",
                        "item_id,session",
                        "item_id,workspace_id"),
                new PersonRows(
                        jdbc, mapper, FUNCTIONS, SESSION_PERSON, "workspace_id,session,subject", "workspace_id") {
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        var gone = eraseRows(frozenScope);
                        gone.forEach(row -> tell(row, frozenScope));
                        return gone.size();
                    }
                });
    }

    /**
     * The sends. What a send wrote stays in the tool, so the request lists its place. A person who only said whether a text
     * was sent gets the row in their export and loses their name in it. The text is about others, so it is not listed.
     */
    private final class Sends extends PersonRows {
        Sends() {
            super(
                    FeedbackDeliveryPersonDataCatalog.this.jdbc,
                    FeedbackDeliveryPersonDataCatalog.this.mapper,
                    FUNCTIONS,
                    "send_intent",
                    "workspace_id,item_id,intent_key,only_settled",
                    "item_id,workspace_id,intent_key,kind,state,reason,receipt,settled_at");
        }

        @Override
        public boolean selectionMustStayUnchanged() {
            return true;
        }

        /** Hephaestus can tell the person something until the step. */
        @Override
        public boolean latePlaces() {
            return true;
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            var gone = eraseRows(frozenScope);
            var known = new HashSet<>(selection.rows());
            // The function holds the item locks until commit. Roll back if a send settled after the last selection, and
            // while the tool has not answered: only the receipt says where the comment is.
            if (gone.stream().map(this::key).anyMatch(row -> !known.contains(row) || sending(row)))
                throw new PersonDataStillRemoving();
            return gone.size();
        }

        private static boolean sending(PersonDataSelection.RowKey row) {
            return Intent.Kind.TELL.name().equals(row.columns().get("kind"))
                    && Intent.State.ATTEMPTING.name().equals(row.columns().get("state"));
        }

        /** Keep the delivery facts the administrator saw, including an attempt without a receipt. */
        @Override
        protected PersonDataSelection.RowKey key(JsonNode row) {
            var values = new LinkedHashMap<>(super.key(row).columns());
            if (!row.required("only_settled").asBoolean()) {
                values.put("state", row.required("state").asString());
                values.put("kind", row.required("kind").asString());
                if (row.hasNonNull("receipt"))
                    values.put("receipt", row.required("receipt").asString());
                if (row.required("removed").asBoolean()) values.put("removed", "true");
            }
            return new PersonDataSelection.RowKey(values);
        }

        /** Adds the address of a comment about the person beside its receipt. A receipt alone opens nothing. */
        @Override
        protected ObjectNode shown(JsonNode row) {
            var shown = super.shown(row);
            boolean comment = row.hasNonNull("receipt")
                    && Intent.Kind.valueOf(row.required("kind").asString()) == Intent.Kind.TELL
                    && !row.required("only_settled").asBoolean();
            return shown.put(
                    "link",
                    comment
                            ? places.link(
                                            row.required("workspace_id").asLong(),
                                            row.required("item_id").asLong(),
                                            row.required("receipt").asString())
                                    .orElse(null)
                            : null);
        }

        /** A claim after the selection can add the person to a send that they only settled. */
        @Override
        protected Map<String, String> identity(PersonDataSelection.RowKey row) {
            var identity = new LinkedHashMap<>(row.columns());
            identity.keySet().removeAll(List.of("only_settled", "state", "kind", "receipt", "removed"));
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
                if (Boolean.parseBoolean(row.get("only_settled")) || row.containsKey("removed")) continue;
                var kind = Intent.Kind.valueOf(Objects.requireNonNull(row.get("kind")));
                var state = Intent.State.valueOf(Objects.requireNonNull(row.get("state")));
                if (sending(new PersonDataSelection.RowKey(row))) pending = true;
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
