package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.context.evidence.ShownWork;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.RestingComment;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.SendPlaces;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection.RowKey;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStillRemoving;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The comments on shared work that can show words of the person, or rest on their work, and do not tell the person. Hephaestus
 * takes them back itself. The step waits for that, and an administrator gets the place of each one that it could not
 * take back. The export names only the comment: it is about somebody else.
 *
 * <p>The preparation binds the person of the admitted erasure, whose scope is frozen in the request.
 */
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
final class RestingComments implements PersonDataCatalog.Store {
    static final String STORE = "resting_comment";

    private static final List<String> COLUMNS =
            List.of("workspace_id", "item_id", "intent_key", "state", "receipt", "removal");

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ApplicationEventPublisher events;
    private final SendPlaces places;
    private final ShownWork shown;
    private final OwnerScope owners;
    private final TransactionTemplate transactions;

    @Override
    public String store() {
        return STORE;
    }

    /** Hephaestus can answer on the person's work at any time. Each pass takes back what is there then. */
    @Override
    public boolean selectionMustStayUnchanged() {
        return false;
    }

    @Override
    public boolean latePlaces() {
        return true;
    }

    @Override
    public PersonDataSelection select(PersonScope person) {
        return new PersonDataSelection(rows(person, looked(person)));
    }

    /** The work of the person has stores of its own that say what is left. A comment holds only the ids in its record. */
    @Override
    public PersonDataSelection left(PersonScope person) {
        return new PersonDataSelection(rows(person, Set.of()));
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        return selection.rows().stream()
                .map(RowKey::columns)
                .map(row -> Map.of(
                        "workspace_id", column(row, "workspace_id"),
                        "item_id", column(row, "item_id"),
                        "intent_key", column(row, "intent_key")))
                .distinct()
                .<JsonNode>map(mapper::valueToTree)
                .toList();
    }

    /** Only the place, and only of a comment that Hephaestus could not take back or cannot say whether it is there. */
    @Override
    public List<ExternalDelivery> externalDeliveries(PersonDataSelection selection) {
        // A Resume appends the new rows to the frozen ones. Read the last state of each comment.
        var latest = new LinkedHashMap<List<String>, Map<String, String>>();
        selection
                .rows()
                .forEach(row -> latest.put(
                        List.of(column(row.columns(), "workspace_id"), column(row.columns(), "intent_key")),
                        row.columns()));
        return latest.values().stream()
                .filter(RestingComments::forAdministrator)
                .flatMap(row -> places
                        .of(
                                Long.parseLong(column(row, "workspace_id")),
                                Long.parseLong(column(row, "item_id")),
                                column(row, "intent_key"),
                                Intent.Kind.TELL,
                                state(row),
                                row.get("receipt"))
                        .stream())
                .distinct()
                .toList();
    }

    /**
     * The erasure deletes the rows that say which work is the person's, so each comment names the person from here to its own
     * step. A comment that was sent since the last pass is taken back too.
     */
    @Override
    public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {
        var looked = looked(frozenScope);
        transactions.executeWithoutResult(_ -> {
            owners.ofPerson(frozenScope.accountId(), frozenScope.identities());
            takeBack(frozenScope, looked);
        });
    }

    private void takeBack(PersonScope frozenScope, Set<String> looked) {
        if (!looked.isEmpty())
            jdbc.query(
                    "SELECT public.hold_person_resting_comments(:writers, :looked)",
                    parameters(frozenScope, looked),
                    (RowCallbackHandler) _ -> {});
        for (var row : rows(frozenScope, Set.of()))
            if (state(row.columns()) == Intent.State.CONFIRMED && removal(row.columns()) == Removal.NONE)
                events.publishEvent(new RestingComment(
                        UUID.randomUUID(),
                        Long.parseLong(column(row.columns(), "workspace_id")),
                        Long.parseLong(column(row.columns(), "item_id")),
                        column(row.columns(), "receipt")));
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        var known = new HashSet<>(selection.rows());
        for (var row : rows(frozenScope, Set.of())) {
            // A removal can end with a refusal after the selection. The next pass then keeps the place.
            if (running(row.columns()) || (forAdministrator(row.columns()) && !known.contains(row)))
                throw new PersonDataStillRemoving();
        }
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT public.erase_person_resting_comments(:writers)",
                parameters(frozenScope, Set.of()),
                Long.class));
    }

    private enum Removal {
        NONE,
        OPEN,
        DONE,
        FAILED
    }

    private static boolean running(Map<String, String> row) {
        return switch (state(row)) {
            case SAVED, ATTEMPTING -> true;
            case CONFIRMED -> removal(row) == Removal.NONE || removal(row) == Removal.OPEN;
            case UNCERTAIN, FAILED, NOT_ATTEMPTED -> false;
        };
    }

    private static boolean forAdministrator(Map<String, String> row) {
        return state(row) == Intent.State.UNCERTAIN
                || (state(row) == Intent.State.CONFIRMED && removal(row) == Removal.FAILED);
    }

    private static Intent.State state(Map<String, String> row) {
        return Intent.State.valueOf(column(row, "state"));
    }

    private static Removal removal(Map<String, String> row) {
        return Removal.valueOf(column(row, "removal"));
    }

    private static String column(Map<String, String> row, String name) {
        return Objects.requireNonNull(row.get(name));
    }

    /** What a sender can have looked at of this person. Nobody can say what an unknown look showed, so it counts too. */
    private Set<String> looked(PersonScope person) {
        var looked = new HashSet<String>();
        shown.of(person).forEach((workspace, work) -> {
            looked.addAll(work.looked());
            looked.add(Looked.unknown(workspace));
        });
        return looked;
    }

    private List<RowKey> rows(PersonScope person, Set<String> looked) {
        return jdbc.query(
                "SELECT r::text FROM public.person_resting_comments(:writers, :looked) r ORDER BY r::text",
                parameters(person, looked),
                (result, _) -> key(mapper.readTree(Objects.requireNonNull(result.getString(1)))));
    }

    private static RowKey key(JsonNode row) {
        var values = new LinkedHashMap<String, String>();
        for (String column : COLUMNS) {
            @Nullable JsonNode value = row.get(column);
            if (value != null && !value.isNull()) values.put(column, value.asString());
        }
        return new RowKey(values);
    }

    private static Map<String, Object> parameters(PersonScope person, Set<String> looked) {
        return Map.of(
                "writers",
                new SqlArrayValue(
                        "text",
                        person.identities().stream()
                                .map(SourceDependencies::writer)
                                .toArray()),
                "looked",
                new SqlArrayValue("text", looked.toArray()));
    }
}
