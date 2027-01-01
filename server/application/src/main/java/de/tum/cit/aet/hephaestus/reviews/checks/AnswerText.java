package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * The words in Checks, Findings and disputes that an erasure can change. The answer itself stays: it is about the work.
 * The caller has bound the workspace.
 */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
@NamedInterface(name = "admission", propagate = false)
public class AnswerText {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** A quote is exact or it is gone. Every other text can lose only the words of the person. */
    private enum Field {
        EXPLANATION("review_check", "explanation", "explanation=:words"),
        REQUIREMENT("review_check", "requirement_quote", "requirement_quote=NULL"),
        STATEMENT("finding_version", "statement", "statement=:words"),
        CONSEQUENCE("finding_version", "explanation", "explanation=:words"),
        REASON("dispute", "reason", "reason=left(:words,4000)"),
        DECISION("dispute", "decision_reason", "decision_reason=left(:words,4000)"),
        NOTE("evidence", "note", "note=:words"),
        SEARCH("evidence", "search_text", "search_text=:words"),
        QUOTE(
                "evidence",
                "nullif(concat(quote_before,quote,quote_after),'')",
                "quote=NULL,quote_before=NULL,quote_after=NULL");

        private final String table;
        private final String words;
        private final String change;

        Field(String table, String words, String change) {
            this.table = table;
            this.words = words;
            this.change = change;
        }
    }

    private record Text(UUID id, String words) {}

    public static Set<String> tables() {
        return Stream.of(Field.values()).map(field -> "reviews." + field.table).collect(Collectors.toSet());
    }

    /** The texts that the person alone wrote. */
    public void writtenBy(
            long workspace, @Nullable Long account, List<PersonIdentity> identities, Consumer<String> words) {
        jdbc.sql("""
                WITH mine AS (
                  SELECT e.evidence_id FROM reviews.evidence_person e
                  WHERE e.workspace_id=:workspace AND (e.account_id=cast(:account AS bigint) OR e.provider_user_id IN (
                    SELECT u.id FROM public.provider_user u
                    JOIN jsonb_to_recordset(cast(:identities AS jsonb)) AS i("serverId" bigint, subject text, "teamId" text)
                      ON i."serverId"=u.server_id AND i.subject=u.provider_user_key
                        AND coalesce(i."teamId",'')=u.provider_team_id)))
                SELECT reason FROM reviews.dispute
                  WHERE workspace_id=:workspace AND created_by_id=cast(:account AS bigint) AND reason IS NOT NULL
                UNION ALL
                SELECT decision_reason FROM reviews.dispute
                  WHERE workspace_id=:workspace AND decided_by_id=cast(:account AS bigint)
                UNION ALL
                SELECT e.quote FROM reviews.evidence e
                  WHERE e.workspace_id=:workspace AND e.quote IS NOT NULL AND e.id IN (SELECT evidence_id FROM mine)
                    AND (SELECT count(*) FROM reviews.evidence_person p WHERE p.evidence_id=e.id)
                      =(SELECT count(*) FROM mine WHERE mine.evidence_id=e.id)
                """)
                .param("workspace", workspace)
                .param("account", account)
                .param("identities", json.writeValueAsString(identities))
                .query((row, _) -> Objects.requireNonNull(row.getString(1)))
                .list()
                .forEach(words);
    }

    /**
     * Replaces each text that {@code redact} changes.
     *
     * @return how many texts changed
     */
    public long replace(long workspace, UnaryOperator<String> redact) {
        long changed = 0;
        for (var field : Field.values()) {
            var texts = jdbc.sql("SELECT id," + field.words + " FROM reviews." + field.table
                            + " WHERE workspace_id=:workspace AND " + field.words + " IS NOT NULL")
                    .param("workspace", workspace)
                    .query((row, _) -> new Text(
                            Objects.requireNonNull(row.getObject(1, UUID.class)),
                            Objects.requireNonNull(row.getString(2))))
                    .list();
            for (var text : texts) {
                var words = redact.apply(text.words());
                if (words.equals(text.words())) continue;
                var update = jdbc.sql("UPDATE reviews." + field.table + " SET " + field.change
                                + " WHERE workspace_id=:workspace AND id=:id")
                        .param("workspace", workspace)
                        .param("id", text.id());
                changed += (field.change.contains(":words") ? update.param("words", words) : update).update();
            }
        }
        return changed;
    }
}
