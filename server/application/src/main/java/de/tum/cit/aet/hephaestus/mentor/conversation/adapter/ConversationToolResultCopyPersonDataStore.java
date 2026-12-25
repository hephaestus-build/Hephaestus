package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationRedactionSeed;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OutlinePersonCopyScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationRedactionSeeds;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.conversation.BasisSourceEdge;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextChanges;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationSandboxCopies;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.PersonChannelWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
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
import org.springframework.jdbc.support.SqlArrayValue;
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
 * <p>Outline copies are selected by the documents the person wrote, edited or worked on: every entry of an attempt
 * that opened the archive file holding one of them ({@link ConversationBasis#entriesThatReadSources}), erased entries
 * too. A turn from before documents were bound to their basis names only the instance and team it could read
 * ({@code conversation_turn.outline_context}). It is selected by the person's Outline identities, which a tombstone
 * leaves, so its answers go even after the document is gone. The selection freezes scope, not entries, so entries
 * written after the preview are redacted too.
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

    /**
     * The turn {@code t} names the source {@code k} in {@code outline_context}. A source without a team, from an
     * identity of the whole instance, names every team of that instance. {@code LegacyOutlineContextRemovalTest} says
     * when this selection can go.
     */
    private static final String NAMES_THE_SOURCE = """
            t.outline_context @> jsonb_build_array(
                CASE WHEN k.value ->> 'team' = '' THEN k.value - 'team' ELSE k.value END)
            """;

    /** The turn {@code t} names one of the {@code :sources}. */
    private static final String NAMES_A_SOURCE = """
            EXISTS (SELECT 1 FROM jsonb_array_elements(CAST(:sources AS jsonb)) AS k(value) WHERE %s)
            """.formatted(NAMES_THE_SOURCE);

    private static final TypeReference<Set<UUID>> SANDBOX_IDS = new TypeReference<>() {};
    private static final TypeReference<List<OutlinePersonCopyScope.Source>> OUTLINE_SOURCES = new TypeReference<>() {};

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ConversationRedaction redaction;
    private final ConversationContextChanges contextChanges;
    private final ConversationContextFence contextFence;
    private final ConversationSandboxCopies sandboxCopies;
    private final WorkspaceMemberships memberships;
    private final PersonChannelWorkspaces channelWorkspaces;
    private final Optional<OutlinePersonCopyScope> outline;
    private final ConversationBasis basis;

    ConversationToolResultCopyPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            ConversationRedaction redaction,
            ConversationContextChanges contextChanges,
            ConversationContextFence contextFence,
            ConversationSandboxCopies sandboxCopies,
            WorkspaceMemberships memberships,
            PersonChannelWorkspaces channelWorkspaces,
            Optional<OutlinePersonCopyScope> outline,
            ConversationBasis basis) {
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
        this.channelWorkspaces = channelWorkspaces;
        this.outline = outline;
        this.basis = basis;
    }

    @Override
    public PersonDataSelection select(PersonScope person) {
        boolean onlyOutline =
                outline.filter(source -> source.onlyOutline(person)).isPresent();
        Set<Long> broad = onlyOutline
                ? new TreeSet<>()
                : new TreeSet<>(jdbc.query(
                        """
                SELECT person.workspace_id FROM (%s) person
                WHERE person.workspace_id IS NOT NULL
                """.formatted(PERSON_WORKSPACES), parameters(person, mapper), (rs, row) -> rs.getLong(1)));
        broad.addAll(channelWorkspaces.find(person));
        List<OutlinePersonCopyScope.Source> identities = identitySources(person);
        Set<Long> legacy = legacySources(identities).keySet();
        var found = new TreeSet<>(broad);
        found.addAll(legacy);
        found.addAll(documentWorkspaces(person));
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
                        // Every source of the person, not only those that a turn names: the release before this one
                        // stops at a row that lacks one.
                        "outline_sources",
                                mapper.writeValueAsString(legacy.contains(workspace) ? identities : List.of()),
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
            if (!source.selectSources(frozenScope).complete())
                throw new PersonDataSelectionIncomplete("The frozen erasure is missing Outline documents");
            // An Outline server that was connected after the selection adds a source to the person. The selection may
            // lack it as long as no turn names it: there is no copy to leave behind.
            Map<Long, Set<OutlinePersonCopyScope.Source>> required = legacySources(identitySources(frozenScope));
            for (var row : perWorkspace(selection)) {
                if (!outlineSources(row).containsAll(required.getOrDefault(workspace(row), Set.of())))
                    throw new PersonDataSelectionIncomplete("The frozen erasure is missing Outline copy sources");
            }
            if (!copies.keySet().containsAll(required.keySet())
                    || !copies.keySet().containsAll(documentWorkspaces(frozenScope)))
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

    private List<OutlinePersonCopyScope.Source> identitySources(PersonScope person) {
        return outline.map(source -> source.identitySources(person)).orElseGet(List::of);
    }

    /**
     * Which of the {@code sources} the turns of each workspace name. Only a turn from before documents were bound to
     * their basis names the Outline instances and teams that it could read, in {@code outline_context}.
     */
    private Map<Long, Set<OutlinePersonCopyScope.Source>> legacySources(List<OutlinePersonCopyScope.Source> sources) {
        if (sources.isEmpty()) return Map.of();
        Map<Long, Set<OutlinePersonCopyScope.Source>> named = new TreeMap<>();
        jdbc.query("""
                SELECT DISTINCT t.workspace_id, k.value ->> 'origin', k.value ->> 'team'
                FROM conversation_turn t JOIN jsonb_array_elements(CAST(:sources AS jsonb)) AS k(value) ON %s
                """.formatted(NAMES_THE_SOURCE), Map.of("sources", mapper.writeValueAsString(sources)), rs -> {
            named.computeIfAbsent(rs.getLong(1), workspace -> new LinkedHashSet<>())
                    .add(new OutlinePersonCopyScope.Source(
                            Objects.requireNonNull(rs.getString(2)), Objects.requireNonNull(rs.getString(3))));
        });
        return named;
    }

    /**
     * The workspaces of the person's Outline documents, and those where an attempt bound one to its basis. A workspace
     * whose turns have not read a document yet is selected too: a turn there can bind it before the step holds the fence.
     * A tombstoned document is no longer the person's, and its tombstone already erased the attempts that read it.
     */
    private Set<Long> documentWorkspaces(PersonScope person) {
        Set<Long> found = new TreeSet<>(
                outline.map(source -> source.selectSources(person).sources().keySet())
                        .orElseGet(Set::of));
        if (person.outlineDocumentIds().isEmpty()) return found;
        found.addAll(jdbc.query(
                """
                SELECT DISTINCT workspace_id FROM basis_source_edge
                WHERE source_kind = 'OUTLINE_DOCUMENT' AND source_id = ANY(:documents)
                """,
                Map.of(
                        "documents",
                        new SqlArrayValue("bigint", person.outlineDocumentIds().toArray())),
                (rs, row) -> rs.getLong(1)));
        return found;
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
            // The attempts that opened a file holding one of the person's documents, with what derives from them.
            redaction.redactWithReaders(basis.entriesThatReadSources(
                    workspaceId, BasisSourceEdge.SourceKind.OUTLINE_DOCUMENT, frozenScope.outlineDocumentIds()));
            if (!sources.isEmpty()) {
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
     * What {@link #erase} will redact in the owner's conversations (#5668): the same three reads per workspace, without
     * the fence, the locks and the context change, which only the step needs.
     */
    @Override
    public ConversationRedactionSeed pendingConversationRedaction(
            PersonDataSelection selection, PersonScope frozenScope, long ownerAccountId) {
        var derived = new LinkedHashSet<UUID>();
        var readers = new LinkedHashSet<UUID>();
        for (var row : perWorkspace(selection)) {
            long workspaceId = workspace(row);
            if (broad(row)) derived.addAll(broadSeed(workspaceId, ownerAccountId));
            readers.addAll(basis.entriesThatReadSourcesOf(
                    workspaceId,
                    BasisSourceEdge.SourceKind.OUTLINE_DOCUMENT,
                    frozenScope.outlineDocumentIds(),
                    ownerAccountId));
            var sources = outlineSources(row);
            if (!sources.isEmpty()) readers.addAll(outlineSeed(workspaceId, sources, ownerAccountId));
        }
        return new ConversationRedactionSeed(derived, readers);
    }

    /**
     * The tool results of the workspace that can copy anyone's data, which the step redacts with what derives from them.
     * Also the erased ones: the Slack retention erases a result long before the answers after it.
     */
    private List<UUID> broadSeed(long workspaceId, @Nullable Long ownerAccountId) {
        var params = new MapSqlParameterSource("workspaceId", workspaceId).addValue("owner", ownerAccountId);
        return jdbc.query(
                """
                SELECT e.id FROM conversation_entry e
                WHERE e.workspace_id=:workspaceId AND %s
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
                  AND %s
                  AND %s
                """.formatted(ConversationEntryRepository.COPIES_PERSON_DATA, NAMES_A_SOURCE, OWNER),
                params,
                (rs, index) -> Objects.requireNonNull(rs.getObject(1, UUID.class)));
    }
}
