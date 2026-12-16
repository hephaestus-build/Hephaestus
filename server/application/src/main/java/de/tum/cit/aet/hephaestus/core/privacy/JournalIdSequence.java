package de.tum.cit.aet.hephaestus.core.privacy;

import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The ID sequences behind the whole-number IDs that a privacy fact can name. A restore takes each sequence back to its
 * backup, but the journal keeps the IDs of later facts. Each column is a bigint identity column with {@code CACHE 1}.
 * Every other ID that a fact names is a UUID, a provider's ID or a day.
 */
enum JournalIdSequence {
    ACCOUNT("account"),
    WORKSPACE("workspace"),
    CONNECTION("connection"),
    REPOSITORY("repository"),
    REPOSITORY_MONITOR("repository_to_monitor"),
    ITEM("item"),
    SLACK_MESSAGE("slack_message"),
    CONSENT_DECISION("consent_decision");

    private final String table;

    JournalIdSequence(String table) {
        this.table = table;
    }

    /** The name of the sequence in the journal event: its table. */
    String table() {
        return table;
    }

    String sequence() {
        return "public." + table + "_id_seq";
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
}
