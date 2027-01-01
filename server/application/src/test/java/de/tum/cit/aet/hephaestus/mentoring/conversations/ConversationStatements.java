package de.tum.cit.aet.hephaestus.mentoring.conversations;

import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import java.util.List;
import java.util.regex.Pattern;

/** The measured statements that read or write a table which the conversation's owner policy guards. */
public final class ConversationStatements {
    private static final Pattern TABLES =
            Pattern.compile("(?i)\\b(?:from|join|update|into)\\s+(?:public\\.)?conversation(?:_entry|_turn)?\\b");

    private ConversationStatements() {}

    public static List<SqlStatementCounter.Sent> of(SqlStatementCounter.Measurement<?> measured) {
        return measured.sent().stream()
                .filter(statement -> TABLES.matcher(statement.sql()).find())
                .toList();
    }
}
