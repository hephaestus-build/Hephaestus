package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ResearchSubjectReference;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The ID sequences behind the whole-number IDs that a privacy fact can name. A restore takes each sequence back to its
 * backup, but the journal keeps the IDs of later facts, so recovery moves each sequence past them. Each sequence has
 * {@code CACHE 1}. Every other ID that a fact names is a UUID, a provider's ID or a day.
 */
enum JournalIdSequence {
    ACCOUNT("account", "accountId"),
    WORKSPACE("workspace", "workspaceId"),
    CONNECTION("connection", "connectionId"),
    /**
     * The rows of GitLab and GitHub take their IDs from one sequence. An earlier release had one sequence for each
     * table, and its marks name them. The shared sequence started above the IDs of both, so their marks count for it.
     */
    TOOL_ROW(
            "tool_row",
            "public.tool_row_id_seq",
            List.of("repositoryId", "monitorId"),
            List.of("public.git_repository", "gitlab.connected_project", "github.connected_repository"),
            Set.of("repository", "repository_to_monitor")),
    ITEM("item", "itemId"),
    /** The table moved to the schema of Slack. Its mark keeps the name that stored facts give the sequence. */
    SLACK_MESSAGE("slack_message", "slack.message_id_seq", List.of("messageId"), List.of("slack.message"), Set.of()),
    CONSENT_DECISION("consent_decision", "consentId"),
    LOGIN_PROVIDER("login_provider", "loginProviderId");

    private final String mark;
    private final String sequence;

    @SuppressWarnings("ImmutableEnumChecker") // every constant passes an unmodifiable List.of
    private final List<String> references;

    @SuppressWarnings("ImmutableEnumChecker") // every constant passes an unmodifiable List.of
    private final List<String> tables;

    @SuppressWarnings("ImmutableEnumChecker") // every constant passes an unmodifiable Set.of
    private final Set<String> earlierMarks;

    JournalIdSequence(String table, String reference) {
        this(table, "public." + table + "_id_seq", List.of(reference), List.of("public." + table), Set.of());
    }

    JournalIdSequence(
            String mark, String sequence, List<String> references, List<String> tables, Set<String> earlierMarks) {
        this.mark = mark;
        this.sequence = sequence;
        this.references = references;
        this.tables = tables;
        this.earlierMarks = earlierMarks;
    }

    /** The name of the sequence in the journal event and in a manifest fact's {@code idMarks}. */
    String mark() {
        return mark;
    }

    String sequence() {
        return sequence;
    }

    /** SQL for the highest ID that the sequence gave out or that a row which a fact can name holds. */
    String highest() {
        return tables.stream()
                .map(table -> "(SELECT COALESCE(max(id), 0) FROM " + table + ")")
                .collect(Collectors.joining(", ", "GREATEST((SELECT last_value FROM " + sequence() + "), ", ")"));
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
                    .filter(candidate -> candidate.mark.equals(name) || candidate.earlierMarks.contains(name))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Unknown ID sequence"));
            // A JSON null reaches the map despite its type.
            if (mark == null || mark < 1) throw new IllegalArgumentException("Invalid ID mark");
            highest.merge(sequence, mark, Math::max);
        });
    }
}
