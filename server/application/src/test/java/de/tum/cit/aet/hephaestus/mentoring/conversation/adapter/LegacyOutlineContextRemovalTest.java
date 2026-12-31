package de.tum.cit.aet.hephaestus.mentoring.conversation.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * #5277 P6: the reminder to remove the selection of {@code conversation_turn.outline_context}. The release after
 * 2026-12-01 stops writing the column, so its rows can only age out. An entry keeps the conversation retention, 400 days
 * and the two weeks before, and a later answer that derives from one keeps its own. Thus no date proves that the rows
 * are gone, and the reminder asks for the query that does.
 */
@Tag("unit")
class LegacyOutlineContextRemovalTest {

    /** The release date plus the 414 days of conversation retention. */
    private static final LocalDate REVISIT = LocalDate.of(2028, 1, 19);

    /** Counts the unredacted entries of a turn that names its Outline sources, and of every answer derived from one. */
    private static final String REMAINING_ROWS = """
            WITH RECURSIVE legacy AS (
                SELECT e.id FROM conversation_entry e
                JOIN conversation_turn t ON t.id = e.turn_id AND t.workspace_id = e.workspace_id
                WHERE t.outline_context IS NOT NULL
              UNION
                SELECT r.id FROM legacy l
                JOIN text_source b ON b.source_kind = 'ENTRY' AND b.entry_id = l.id
                JOIN conversation_entry r ON r.basis_id = b.basis_id
            )
            SELECT count(*) FROM conversation_entry e JOIN legacy l ON l.id = e.id WHERE e.redacted_at IS NULL
            """;

    @Test
    void shouldRemindToRemoveTheLegacyOutlineContextSelection() {
        assertThat(LocalDate.now(ZoneOffset.UTC))
                .as("""
                        Run this query on the instances that run Hephaestus:
                        %s
                        If it counts 0 everywhere, remove the outline_context branch of \
                        ConversationToolResultCopyPersonDataStore, OutlinePersonCopyScope.identitySources and the \
                        column. Otherwise, move REVISIT by 414 days.""".formatted(REMAINING_ROWS))
                .isBefore(REVISIT);
    }
}
