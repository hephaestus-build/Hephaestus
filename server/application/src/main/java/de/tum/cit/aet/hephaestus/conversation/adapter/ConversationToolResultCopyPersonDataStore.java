package de.tum.cit.aet.hephaestus.conversation.adapter;

import de.tum.cit.aet.hephaestus.conversation.ConversationContextChanges;
import de.tum.cit.aet.hephaestus.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.conversation.spi.ConversationSandboxCopies;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationRedactionSeed;
import de.tum.cit.aet.hephaestus.core.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OutlinePersonCopyScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonConversationRedactionSeeds;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceMemberships;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Redacts the tool results that may copy anyone's data ({@link ConversationEntryRepository#COPIES_PERSON_DATA}) in each
 * workspace where another person's Hephaestus conversation may have read this person's data, together with answers derived
 * from those results. A tool result that copies no
 * one's, such as a {@code show_feedback} result, stays: the app reads it to show the feedback Hephaestus showed. Before
 * any step of the erasure, it deletes the physical sandbox copies of those workspaces and of the person's personal space,
 * and a failed deletion stops the erasure until a retry deletes them.
 *
 * <p>Outline copies are selected by the exact instance and team recorded before a turn receives its context.
 * The selection freezes scope, not entries, so tool results written after the preview are redacted too.
 * This step runs last, after every step that erases a source that a context folder result ({@code read},
 * {@code bash}, {@code load_context}) reads. It holds the context fence of each workspace it selects and revokes their
 * turn sandboxes ({@link ConversationContextFence}), so a turn there either ended before the step selected, or cannot end
 * after it and starts again. A turn that starts after it reads erased sources. They are Hephaestus's runtime
 * memory, not anyone's record, and Hephaestus reads current data again when it needs it. They are never exported.
 */
final class ConversationToolResultCopyPersonDataStore extends JdbcPersonDataStore
        implements PersonConversationRedactionSeeds {
    /** After every other step, including the steps that erase the sources the context folder reads. */
    static final int ORDER = Integer.MAX_VALUE;

    private static final String PERSON_WORKSPACES = """
            SELECT workspace_id FROM slack_thread WHERE id = ANY(:conversations)
            UNION SELECT workspace_id FROM item
                WHERE kind IN ('scm.issue', 'scm.pull_request') AND source_id = ANY(:items)
            UNION SELECT workspace_id FROM review_job WHERE id = ANY(:derivedJobs)
            """;

    /** Every entry, or only those in the owner's conversations: a walk from an entry stays in its conversation tree. */
    private static final String OWNER = """
            (CAST(:owner AS bigint) IS NULL OR EXISTS (
                SELECT 1 FROM conversation c
                WHERE c.id=e.conversation_id AND c.workspace_id=e.workspace_id AND c.account_id=:owner))
            """;

    private static final TypeReference<Set<UUID>> SANDBOX_IDS = new TypeReference<>() {};
    private static final TypeReference<List<OutlinePersonCopyScope.Source>> OUTLINE_SOURCES = new TypeReference<>() {};

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ConversationRedaction redaction;
    private final ConversationContextChanges contextChanges;
    private final ConversationContextFence contextFence;
    private final ConversationSandboxCopies sandboxCopies;
    private final WorkspaceMemberships memberships;
    private final Optional<OutlinePersonCopyScope> outline;

    ConversationToolResultCopyPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            ConversationRedaction redaction,
            ConversationContextChanges contextChanges,
            ConversationContextFence contextFence,
            ConversationSandboxCopies sandboxCopies,
            WorkspaceMemberships memberships,
            Optional<OutlinePersonCopyScope> outline) {
        super(
                jdbc,
                mapper,
                ConversationEntryRepository.COPIES_PERSON_DATA_STORE,
                "conversation_entry",
                "FALSE",
                "workspace_id",
                "workspace_id",
                "",
                ORDER);
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.redaction = redaction;
        this.contextChanges = contextChanges;
        this.contextFence = contextFence;
        this.sandboxCopies = sandboxCopies;
        this.memberships = memberships;
        this.outline = outline;
    }

    @Override
    public PersonDataSelection select(PersonScope person) {
        boolean onlyOutline =
                outline.filter(source -> source.onlyOutline(person)).isPresent();
        Set<Long> broad = onlyOutline
                ? Set.of()
                : new TreeSet<>(jdbc.query(
                        """
                SELECT person.workspace_id FROM (%s) person
                WHERE person.workspace_id IS NOT NULL
                """.formatted(PERSON_WORKSPACES), parameters(person, mapper), (rs, row) -> rs.getLong(1)));
        Map<Long, List<OutlinePersonCopyScope.Source>> sources =
                outline.map(source -> source.selectSources(person).sources()).orElseGet(Map::of);
        var found = new TreeSet<>(broad);
        found.addAll(sources.keySet());
        // The person's personal space too: no other person's conversation runs there, but its sandboxes hold the
        // person's own copies, and the space's erasure step relies on this store to delete them.
        if (person.accountId() != null) {
            var memberWorkspaces = memberships.workspaceIds(person.accountId());
            found.addAll(memberWorkspaces);
            if (!onlyOutline) broad.addAll(memberWorkspaces);
        }
        List<Long> workspaces = List.copyOf(found);
        var copies = sandboxCopies.snapshot(Set.copyOf(workspaces));
        return new PersonDataSelection(workspaces.stream()
                .map(workspace -> new PersonDataSelection.RowKey(Map.of(
                        "workspace_id", workspace.toString(),
                        "broad", Boolean.toString(broad.contains(workspace)),
                        "outline_sources", mapper.writeValueAsString(sources.getOrDefault(workspace, List.of())),
                        "sandbox_ids",
                                mapper.writeValueAsString(Objects.requireNonNull(copies.get(workspace)).stream()
                                        .sorted()
                                        .toList()))))
                .toList());
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        return List.of();
    }

    /**
     * Also every current workspace of the frozen account, its personal space included: a resumed erasure deletes their
     * physical copies whatever an interrupted attempt left, and a selection frozen before the personal space was
     * selected here still reaches it.
     */
    @Override
    public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {
        var copies = new HashMap<>(frozenCopies(selection));
        outline.ifPresent(source -> {
            var current = source.selectSources(frozenScope);
            if (!current.complete())
                throw new PersonDataSelectionIncomplete("The frozen erasure is missing Outline documents");
            Map<Long, List<OutlinePersonCopyScope.Source>> required = current.sources();
            if (!frozenScope.outlineDocumentIds().isEmpty()
                    && selection.rows().stream()
                            .allMatch(row -> outlineSources(row).isEmpty()))
                throw new PersonDataSelectionIncomplete("The frozen erasure has no Outline copy sources");
            for (var row : perWorkspace(selection)) {
                long workspaceId = workspace(row);
                var sources = outlineSources(row);
                if (!sources.containsAll(required.getOrDefault(workspaceId, List.of())))
                    throw new PersonDataSelectionIncomplete("The frozen erasure is missing Outline copy sources");
                if (!sources.isEmpty()) requireCopyProvenance(workspaceId, frozenScope);
            }
            if (!copies.keySet().containsAll(required.keySet()))
                throw new PersonDataSelectionIncomplete("The frozen erasure is missing Outline copy workspaces");
        });
        if (frozenScope.accountId() != null)
            memberships
                    .workspaceIds(frozenScope.accountId())
                    .forEach(workspace -> copies.putIfAbsent(workspace, Set.of()));
        sandboxCopies.erase(copies);
    }

    /**
     * One row per workspace. A resumed erasure's selection can hold two rows of a workspace, the frozen one and the one
     * found since (#5258): the workspace then takes the sources and sandboxes of both, and stays broad once it was.
     */
    private Collection<PersonDataSelection.RowKey> perWorkspace(PersonDataSelection selection) {
        Map<Long, PersonDataSelection.RowKey> merged = new TreeMap<>();
        selection.rows().forEach(row -> merged.merge(workspace(row), row, this::mergeRow));
        return merged.values();
    }

    private PersonDataSelection.RowKey mergeRow(PersonDataSelection.RowKey frozen, PersonDataSelection.RowKey fresh) {
        var sources = new LinkedHashSet<>(outlineSources(frozen));
        sources.addAll(outlineSources(fresh));
        var sandboxes = new TreeSet<>(frozenSandboxes(frozen));
        sandboxes.addAll(frozenSandboxes(fresh));
        return new PersonDataSelection.RowKey(Map.of(
                "workspace_id", Long.toString(workspace(frozen)),
                "broad", Boolean.toString(broad(frozen) || broad(fresh)),
                "outline_sources", mapper.writeValueAsString(List.copyOf(sources)),
                "sandbox_ids", mapper.writeValueAsString(List.copyOf(sandboxes))));
    }

    /** A row frozen before the store recorded it is broad, as {@link #erase} reads it. */
    private static boolean broad(PersonDataSelection.RowKey row) {
        return Boolean.parseBoolean(row.columns().getOrDefault("broad", "true"));
    }

    private Map<Long, Set<UUID>> frozenCopies(PersonDataSelection selection) {
        return perWorkspace(selection).stream()
                .collect(Collectors.toUnmodifiableMap(
                        row -> Long.valueOf(Objects.requireNonNull(row.columns().get("workspace_id"))),
                        this::frozenSandboxes));
    }

    private Set<UUID> frozenSandboxes(PersonDataSelection.RowKey row) {
        return Objects.requireNonNull(
                mapper.readValue(Objects.requireNonNull(row.columns().get("sandbox_ids")), SANDBOX_IDS));
    }

    private static long workspace(PersonDataSelection.RowKey row) {
        return Long.parseLong(Objects.requireNonNull(row.columns().get("workspace_id")));
    }

    private List<OutlinePersonCopyScope.Source> outlineSources(PersonDataSelection.RowKey row) {
        return Objects.requireNonNull(
                mapper.readValue(row.columns().getOrDefault("outline_sources", "[]"), OUTLINE_SOURCES));
    }

    private void requireCopyProvenance(long workspaceId, PersonScope scope) {
        Boolean unknown = jdbc.queryForObject(
                """
                SELECT EXISTS(
                  SELECT 1 FROM conversation_entry e
                  LEFT JOIN conversation_turn t ON t.id=e.turn_id AND t.workspace_id=e.workspace_id
                  WHERE e.workspace_id=:workspaceId AND e.redacted_at IS NULL AND %s
                    AND e.account_id<>:erasedAccountId
                    AND t.outline_context IS NULL)
                """.formatted(ConversationEntryRepository.COPIES_PERSON_DATA),
                Map.of(
                        "workspaceId",
                        workspaceId,
                        "erasedAccountId",
                        Objects.requireNonNullElse(scope.accountId(), -1L)),
                Boolean.class);
        if (Boolean.TRUE.equals(unknown))
            throw new IllegalStateException("Outline conversation copies have no recorded source");
    }

    /**
     * Counts workspaces, matching the preview. It holds the context fence of every selected workspace before it selects a
     * row, so a turn's write in flight there commits first and is found, and its revocation commits with the redaction, so
     * no turn there stores anything after it. A turn of another workspace keeps what it writes.
     */
    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        var workspaces = perWorkspace(selection);
        contextFence.exclude(workspaces.stream()
                .map(ConversationToolResultCopyPersonDataStore::workspace)
                .toList());
        for (var row : workspaces) {
            long workspaceId = workspace(row);
            var sources = outlineSources(row);
            if (broad(row)) redaction.redactWithDerived(broadSeed(workspaceId, null));
            if (!sources.isEmpty()) {
                requireCopyProvenance(workspaceId, frozenScope);
                // The exact turns name what read the source, so only their basis readers go with them, and no
                // later answer of the conversation.
                redaction.redactWithReaders(outlineSeed(workspaceId, sources, null));
            }
            // A running turn may hold a physical copy even when it stored no ledger entry yet.
            contextChanges.changed(workspaceId);
        }
        return workspaces.size();
    }

    /**
     * What {@link #erase} will redact in the owner's conversations (#5668): the same two reads per workspace, without the
     * fence, the provenance check and the context change, which only the step needs.
     */
    @Override
    public ConversationRedactionSeed pendingConversationRedaction(
            PersonDataSelection selection, PersonScope frozenScope, long ownerAccountId) {
        var derived = new LinkedHashSet<UUID>();
        var readers = new LinkedHashSet<UUID>();
        for (var row : perWorkspace(selection)) {
            long workspaceId = workspace(row);
            if (broad(row)) derived.addAll(broadSeed(workspaceId, ownerAccountId));
            var sources = outlineSources(row);
            if (!sources.isEmpty()) readers.addAll(outlineSeed(workspaceId, sources, ownerAccountId));
        }
        return new ConversationRedactionSeed(derived, readers);
    }

    /** The tool results of the workspace that can copy anyone's data, which the step redacts with what derives from them. */
    private List<UUID> broadSeed(long workspaceId, @Nullable Long ownerAccountId) {
        var params = new MapSqlParameterSource("workspaceId", workspaceId).addValue("owner", ownerAccountId);
        return jdbc.query(
                """
                SELECT e.id FROM conversation_entry e
                WHERE e.workspace_id=:workspaceId AND e.redacted_at IS NULL AND %s
                  AND %s
                """.formatted(ConversationEntryRepository.COPIES_PERSON_DATA, OWNER),
                params,
                (rs, index) -> Objects.requireNonNull(rs.getObject(1, UUID.class)));
    }

    /** The entries of the turns that received one of the sources in their context, which the step redacts with readers. */
    private List<UUID> outlineSeed(
            long workspaceId, List<OutlinePersonCopyScope.Source> sources, @Nullable Long ownerAccountId) {
        var params = new MapSqlParameterSource("workspaceId", workspaceId)
                .addValue("sources", mapper.writeValueAsString(sources))
                .addValue("owner", ownerAccountId);
        return jdbc.query(
                """
                SELECT e.id FROM conversation_entry e
                JOIN conversation_turn t ON t.id=e.turn_id AND t.workspace_id=e.workspace_id
                WHERE e.workspace_id=:workspaceId AND e.redacted_at IS NULL
                  AND (e.kind IN ('ANSWER','DIGEST','SYSTEM') OR (%s))
                  AND EXISTS (SELECT 1 FROM jsonb_array_elements(CAST(:sources AS jsonb)) AS k(value)
                              WHERE t.outline_context @> jsonb_build_array(k.value))
                  AND %s
                """.formatted(ConversationEntryRepository.COPIES_PERSON_DATA, OWNER),
                params,
                (rs, index) -> Objects.requireNonNull(rs.getObject(1, UUID.class)));
    }
}
