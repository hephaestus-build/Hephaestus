package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ResearchSubjectReference;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

/**
 * The ID sequences behind the whole-number IDs that a privacy fact can name. A restore takes each sequence back to its
 * backup, but the journal keeps the IDs of later facts, so recovery moves each sequence past them. Each sequence has
 * {@code CACHE 1}. Every other ID that a fact names is a UUID, a provider's ID or a day.
 */
enum JournalIdSequence {
    ORGANIZATION("organization", "organizationId"),
    ACCOUNT("account", "accountId"),
    WORKSPACE("workspace", "workspaceId"),
    CONNECTION("connection", "connectionId"),
    TOOL_ROW(
            "tool_row",
            "public.tool_row_id_seq",
            List.of("repositoryId", "monitorId"),
            List.of("public.git_repository", "gitlab.connected_project", "github.connected_repository")),
    ITEM("item", "itemId"),
    /** The table moved to the schema of Slack. Its mark keeps the name that stored facts give the sequence. */
    SLACK_MESSAGE("slack_message", "slack.message_id_seq", List.of("messageId"), List.of("slack.message")),
    CONSENT_DECISION("consent_decision", "consentId"),
    LOGIN_PROVIDER("login_provider", "loginProviderId");

    private final String mark;
    private final String sequence;

    @SuppressWarnings("ImmutableEnumChecker") // every constant passes an unmodifiable List.of
    private final List<String> references;

    @SuppressWarnings("ImmutableEnumChecker") // every constant passes an unmodifiable List.of
    private final List<String> tables;

    JournalIdSequence(String table, String reference) {
        this(table, "public." + table + "_id_seq", List.of(reference), List.of("public." + table));
    }

    JournalIdSequence(String mark, String sequence, List<String> references, List<String> tables) {
        this.mark = mark;
        this.sequence = sequence;
        this.references = references;
        this.tables = tables;
    }

    /** The name of the sequence in the journal event and in a manifest fact's {@code idMarks}. */
    String mark() {
        return mark;
    }

    String sequence() {
        return sequence;
    }

    private static boolean workspaceTable(String table) {
        return switch (table) {
            case "public.connection",
                    "public.item",
                    "slack.message",
                    "gitlab.connected_project",
                    "github.connected_repository" -> true;
            default -> false;
        };
    }

    String highest(boolean workspace) {
        return tables.stream()
                .filter(table -> workspaceTable(table) == workspace)
                .map(table -> "(SELECT max(id) FROM " + table
                        + (workspace ? " WHERE workspace_id = public.required_workspace()" : "") + ")")
                .collect(Collectors.joining(", ", "GREATEST(0, ", ") AS " + mark));
    }

    /** One read per scope. The tool sequence covers both shared repositories and their workspace selections. */
    static void includeRows(JdbcTemplate jdbc, Map<JournalIdSequence, Long> highest, boolean workspace) {
        var scope = Arrays.stream(values())
                .filter(sequence -> sequence.tables.stream().anyMatch(table -> workspaceTable(table) == workspace))
                .toList();
        String reads =
                scope.stream().map(sequence -> sequence.highest(workspace)).collect(Collectors.joining(", "));
        jdbc.query("SELECT " + reads, (RowCallbackHandler) row -> {
            for (var sequence : scope) highest.merge(sequence, row.getLong(sequence.mark), Math::max);
        });
    }

    /**
     * The highest ID that each sequence gave out, when the journal writes a fact. A sequence moves outside every
     * transaction, so the value also covers the rows that are still in flight.
     */
    static Map<String, Long> marks(JdbcTemplate jdbc) {
        var sequences = values();
        String reads = Arrays.stream(sequences)
                .map(sequence -> "(SELECT last_value FROM " + sequence.sequence() + ") AS " + sequence.mark)
                .collect(Collectors.joining(", "));
        return Objects.requireNonNull(jdbc.queryForObject("SELECT " + reads, (row, index) -> {
            Map<String, Long> marks = new TreeMap<>();
            for (var sequence : sequences) marks.put(sequence.mark, row.getLong(sequence.mark));
            return marks;
        }));
    }

    /**
     * The IDs that a fact's validated references name, by sequence. A research subject link names an account and the
     * consent decision that granted its use.
     */
    static void named(Map<String, Object> refs, BiConsumer<JournalIdSequence, Long> ids) {
        for (var sequence : values()) {
            for (var reference : sequence.references) {
                if (refs.get(reference) instanceof Long id) ids.accept(sequence, id);
            }
        }
        if (refs.get("connectionIds") instanceof List<?> connections) {
            for (var connection : connections) if (connection instanceof Long id) ids.accept(CONNECTION, id);
        }
        if (refs.get("subjectLinks") instanceof List<?> links) {
            for (var link : links) {
                if (link instanceof ResearchSubjectReference subject) {
                    ids.accept(ACCOUNT, subject.accountId());
                    ids.accept(CONSENT_DECISION, subject.grantId());
                }
            }
        }
    }

    /**
     * Adds the marks of one manifest fact, and keeps the highest mark of each sequence. A sequence that this release
     * does not know, or a mark below 1, makes the manifest invalid.
     */
    static void merge(Map<JournalIdSequence, Long> highest, @Nullable Map<String, Long> marks) {
        if (marks == null) return;
        marks.forEach((name, mark) -> {
            var sequence = Arrays.stream(values())
                    .filter(candidate -> candidate.mark.equals(name))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Unknown ID sequence"));
            // A JSON null reaches the map despite its type.
            if (mark == null || mark < 1) throw new IllegalArgumentException("Invalid ID mark");
            highest.merge(sequence, mark, Math::max);
        });
    }
}
