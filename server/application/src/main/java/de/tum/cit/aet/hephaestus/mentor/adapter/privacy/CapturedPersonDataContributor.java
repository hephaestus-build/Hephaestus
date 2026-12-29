package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationRedactionSeed;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationRedactionSeeds;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.CopiedIdentityMatch;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Retained product custody keeps exact-person selection independent of runtime receipt lifetime. */
final class CapturedPersonDataContributor implements PersonDataCatalog.Store, PersonConversationRedactionSeeds {
    private final PersonDataCatalog.Store store;
    private final PersonBindings bindings;
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    CapturedPersonDataContributor(
            PersonDataContributor store,
            PersonBindings bindings,
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper) {
        this.store = PersonDataCatalog.Store.class.cast(store);
        this.bindings = bindings;
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Override
    public String store() {
        return store.store();
    }

    @Override
    public boolean selectionMustStayUnchanged() {
        return store.selectionMustStayUnchanged();
    }

    @Override
    public int getOrder() {
        return store.getOrder();
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        var rows = store.export(selection, frozenScope);
        if (store.store().equals("review_item")) return reviewItems(rows, selection, frozenScope);
        String ownerTable = switch (store.store()) {
            case "result", "problem", "result_mark" -> "result";
            case "feedback",
                    "feedback_basis",
                    "feedback_response",
                    "feedback_copy",
                    "feedback_decision",
                    "card_command" -> "feedback";
            default -> "";
        };
        if (ownerTable.isEmpty() || rows.isEmpty()) return rows;
        String ownerColumn = store.store().equals(ownerTable) ? "id" : ownerTable + "_id";
        Long accountId = frozenScope.accountId();
        Set<UUID> owned = accountId == null
                ? Set.of()
                : ownedReferences(rows, ownerTable, ownerColumn, accountId, bindings.boardReviews(frozenScope));
        var keys = selection.rows().getFirst().columns().keySet();
        return rows.stream()
                .map(row -> {
                    var reference = row.path(ownerColumn);
                    boolean own = reference.isString() && owned.contains(UUID.fromString(reference.asString()));
                    return own ? withoutOtherWriters(row, accountId) : metadata(row, keys);
                })
                .toList();
    }

    /** A citation names who wrote the quoted words by their account. An export names only the person's own account. */
    private static JsonNode withoutOtherWriters(JsonNode row, @Nullable Long accountId) {
        for (var quoted : row.findParents("quote"))
            if (quoted instanceof ObjectNode citation
                    && !Objects.toString(accountId).equals(citation.path("by").asString(""))) citation.remove("by");
        return row;
    }

    private JsonNode metadata(JsonNode row, Set<String> keys) {
        var metadata = mapper.createObjectNode();
        keys.forEach(key -> metadata.set(key, row.path(key)));
        return metadata;
    }

    /** A person sees an item in full only when each of its results is about them, because its detail is of all. */
    private List<JsonNode> reviewItems(List<JsonNode> rows, PersonDataSelection selection, PersonScope scope) {
        if (rows.isEmpty()) return rows;
        var keys = selection.rows().getFirst().columns().keySet();
        var owned = Set.copyOf(jdbc.query(
                "SELECT r.review_id,r.practice_id,r.item_id FROM result r"
                        + " JOIN jsonb_populate_recordset(NULL::review_item,CAST(:rows AS jsonb)) t"
                        + " USING(workspace_id,review_id,practice_id,item_id)"
                        + " GROUP BY r.workspace_id,r.review_id,r.practice_id,r.item_id"
                        + " HAVING bool_and(coalesce(r.person_account_id=:account,false)"
                        + " OR r.review_id=ANY(:boardReviews))",
                Map.of(
                        "rows",
                        mapper.writeValueAsString(
                                rows.stream().map(row -> metadata(row, keys)).toList()),
                        "account",
                        Objects.requireNonNullElse(scope.accountId(), -1L),
                        "boardReviews",
                        new SqlArrayValue("uuid", bindings.boardReviews(scope).toArray())),
                (row, index) -> new ItemKey(
                        Objects.requireNonNull(row.getObject(1, UUID.class)), row.getLong(2), row.getLong(3))));
        return rows.stream()
                .map(row -> owned.contains(ItemKey.of(row)) ? row : metadata(row, keys))
                .toList();
    }

    private record ItemKey(UUID review, long practice, long item) {
        static ItemKey of(JsonNode row) {
            return new ItemKey(
                    UUID.fromString(row.path("review_id").asString()),
                    row.path("practice_id").asLong(),
                    row.path("item_id").asLong());
        }
    }

    private Set<UUID> ownedReferences(
            List<JsonNode> rows, String table, String column, long accountId, List<UUID> boardReviews) {
        var ids = rows.stream()
                .map(row -> row.path(column))
                .filter(JsonNode::isString)
                .map(row -> UUID.fromString(row.asString()))
                .collect(Collectors.toSet());
        if (ids.isEmpty()) return Set.of();
        // A result of a board review names no person and belongs to the requester.
        String ofBoardReview = table.equals("result") ? " OR t.review_id=ANY(:boardReviews)" : "";
        return Set.copyOf(jdbc.query(
                "SELECT t.id FROM " + table + " t WHERE (t.person_account_id=:account" + ofBoardReview
                        + ") AND t.id=ANY(:ids) AND t.workspace_id=ANY(:workspaces)",
                Map.of(
                        "account",
                        accountId,
                        "ids",
                        new SqlArrayValue("uuid", ids.toArray()),
                        "boardReviews",
                        new SqlArrayValue("uuid", boardReviews.toArray()),
                        "workspaces",
                        new SqlArrayValue(
                                "bigint",
                                rows.stream()
                                        .map(row -> row.path("workspace_id").asLong())
                                        .distinct()
                                        .toArray())),
                (row, index) -> Objects.requireNonNull(row.getObject("id", UUID.class))));
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        return store.erase(selection, frozenScope);
    }

    /** The wrapped store's seed, as its {@link #erase} redacts it; none for a store that redacts no conversation. */
    @Override
    public ConversationRedactionSeed pendingConversationRedaction(
            PersonDataSelection selection, PersonScope frozenScope, long ownerAccountId) {
        return store instanceof PersonConversationRedactionSeeds seeds
                ? seeds.pendingConversationRedaction(selection, frozenScope, ownerAccountId)
                : ConversationRedactionSeed.NONE;
    }

    @Override
    public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {
        store.prepareErasure(selection, frozenScope);
    }

    @Override
    public List<ExternalDelivery> externalDeliveries(PersonDataSelection selection) {
        return store.externalDeliveries(selection);
    }

    /** The exact provider identities under which a capture copied this person's words. */
    static List<PersonCopyIdentity> copiedIdentities(PersonScope person, PersonIdentityResolver identities) {
        if (person.identities().isEmpty()) return List.of();
        var providers = identities.providersOf(person);
        return person.identities().stream()
                .flatMap(identity -> providers.stream()
                        .filter(provider -> provider.id() == identity.providerId()
                                && PersonCopyIdentity.PROVIDER_TYPES.contains(provider.type()))
                        .map(provider -> new PersonCopyIdentity(
                                provider.type(), provider.serverUrl(), identity.subject(), identity.teamId())))
                .distinct()
                .toList();
    }

    @Override
    public PersonDataSelection select(PersonScope person) {
        if (person.identities().isEmpty()) return store.select(person);
        var copied = copiedIdentities(person, bindings.identities());
        if (copied.isEmpty()) return store.select(person);
        var jobs = new LinkedHashSet<>(person.derivedJobIds());
        jobs.addAll(jdbc.query(
                // The person's copies are found by their own index.
                "SELECT DISTINCT captured.job_id FROM jsonb_array_elements(CAST(:copies AS jsonb)) person"
                        + " JOIN review_item_copied_identity copy ON " + CopiedIdentityMatch.PERSON
                        + " JOIN review_item member ON member.review_id=copy.review_id"
                        + " AND member.practice_id=copy.practice_id AND member.item_id=copy.item_id"
                        + " AND member.workspace_id=copy.workspace_id"
                        + " CROSS JOIN LATERAL (SELECT member.job_id UNION ALL SELECT source.value::uuid FROM"
                        + " jsonb_array_elements_text(COALESCE(member.detail->'custody'->'sourceJobIds','[]'::jsonb))"
                        + " source(value)) captured WHERE captured.job_id IS NOT NULL",
                Map.of("copies", mapper.writeValueAsString(copied)),
                (rs, n) -> Objects.requireNonNull(rs.getObject(1, UUID.class))));
        return store.select(new PersonScope(
                person.accountId(),
                person.identities(),
                person.userIds(),
                person.conversationIds(),
                person.outlineDocumentIds(),
                person.scmArtifactIds(),
                List.copyOf(jobs),
                person.names(),
                person.derivedResultIds()));
    }
}
