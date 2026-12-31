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

/**
 * The ID sequences behind the whole-number IDs that a privacy fact can name. A restore takes each sequence back to its
 * backup, but the journal keeps the IDs of later facts, so recovery moves each sequence past them. Each column is a
 * bigint identity column with {@code CACHE 1}. Every other ID that a fact names is a UUID, a provider's ID or a day.
 */
enum JournalIdSequence {
    ACCOUNT("account", "accountId"),
    WORKSPACE("workspace", "workspaceId"),
    CONNECTION("connection", "connectionId"),
    REPOSITORY("repository", "repositoryId"),
    REPOSITORY_MONITOR("repository_to_monitor", "monitorId"),
    ITEM("item", "itemId"),
    SLACK_MESSAGE("slack_message", "slack.message", "messageId"),
    CONSENT_DECISION("consent_decision", "consentId"),
    LOGIN_PROVIDER("login_provider", "loginProviderId");

    private final String table;
    private final String relation;
    private final String reference;

    JournalIdSequence(String table, String reference) {
        this(table, "public." + table, reference);
    }

    /** A table that moved to the schema of its tool keeps the name that stored facts give its sequence. */
    JournalIdSequence(String table, String relation, String reference) {
        this.table = table;
        this.relation = relation;
        this.reference = reference;
    }

    /**
     * The name of the sequence in the journal event and in a manifest fact's {@code idMarks}: the name that its table
     * had when the journal first named it.
     */
    String table() {
        return table;
    }

    /** The table of the sequence, with its schema. */
    String relation() {
        return relation;
    }

    String sequence() {
        return relation + "_id_seq";
    }

    /**
     * The highest ID that each sequence gave out, when the journal writes a fact. A sequence moves outside every
     * transaction, so the value also covers the rows that are still in flight.
     */
    static Map<String, Long> marks(JdbcTemplate jdbc) {
        var sequences = values();
        String reads = Arrays.stream(sequences)
                .map(sequence -> "(SELECT last_value FROM " + sequence.sequence() + ") AS " + sequence.table)
                .collect(Collectors.joining(", "));
        return Objects.requireNonNull(jdbc.queryForObject("SELECT " + reads, (row, index) -> {
            Map<String, Long> marks = new TreeMap<>();
            for (var sequence : sequences) marks.put(sequence.table, row.getLong(sequence.table));
            return marks;
        }));
    }

    /**
     * The IDs that a fact's validated references name, by sequence. A research subject link names an account and the
     * consent decision that granted its use.
     */
    static void named(Map<String, Object> refs, BiConsumer<JournalIdSequence, Long> ids) {
        for (var sequence : values()) {
            if (refs.get(sequence.reference) instanceof Long id) ids.accept(sequence, id);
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
        marks.forEach((table, mark) -> {
            var sequence = Arrays.stream(values())
                    .filter(candidate -> candidate.table.equals(table))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Unknown ID sequence"));
            // A JSON null reaches the map despite its type.
            if (mark == null || mark < 1) throw new IllegalArgumentException("Invalid ID mark");
            highest.merge(sequence, mark, Math::max);
        });
    }
}
