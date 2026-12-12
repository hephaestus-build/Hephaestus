package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaFieldAccess;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffect;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A person's erasure waits only for the retracts of the person's own mentor posts (B40-WAIT row 21). That holds while
 * nothing writes a team-owned mentor effect: the erasure's team retracts copy the owner of a team effect, so there are
 * none either. This fails when production code can write a {@code mentor_effect} row with another owner. It reads the
 * SQL that writes the table, so it finds the owner however the code names it. Code that only reads the team owner, or
 * binds a team to read or settle an existing row, does not trip it.
 *
 * <p>The first writer of a team-owned mentor effect extends the erasure's wait in the same pull request:
 *
 * <ol>
 *   <li>The erasure finds the effect: the row carries the asking person's account, {@code owner_kind = 'TEAM'}, the
 *       team, the workspace and the transport, so {@code MentorEffectRepository.teamCandidates} selects it and
 *       {@code memberTeams} lists its team.
 *   <li>The erasure waits for its retract: {@code MentorEffectErasure} reads the person's team erasure retracts under
 *       each team's binding and records them as removals, as it does the personal ones.
 *   <li>A test proves it: a team case in {@code MentorRetractWaitIntegrationTest}, where the erasure holds until the
 *       team retract settles.
 * </ol>
 *
 * Then that writer's owner expression is allowed here.
 *
 * <p>This is a tripwire against honest mistakes, not a parser of every SQL form. It cannot see SQL that code
 * concatenates at runtime, a write through a Liquibase {@code sql} change that does not spell the statement out, a
 * PL/pgSQL {@code EXECUTE} of built text, a {@code MERGE} into the table, or a Liquibase {@code tableName} in single
 * quotes. It trips on every {@code COPY} of the table, also one that only reads it. A database check that allows only
 * {@code 'PERSONAL'} would see every write, but the enum column rule ({@code EnumColumnConstraintIntegrationTest})
 * requires the check to list every kind, and the first team writer would have to drop it again.
 */
class MentorTeamEffectTripwireTest extends HephaestusArchitectureTest {
    private static final List<Path> SOURCES = List.of(Path.of("src/main/java"), Path.of("src/main/resources"));
    /** The table name, also schema-qualified or quoted, as SQL in a text block or an escaped Java string spells it. */
    private static final String TABLE = "(?:\\\\?\"?public\\\\?\"?\\.)?\\\\?\"?mentor_effect\\\\?\"?(?![a-z0-9_])";

    private static final Pattern INSERT = Pattern.compile("(?i)insert\\s+into\\s+" + TABLE);
    private static final Pattern UNQUOTED_INSERT =
            Pattern.compile("(?i)insert\\s+into\\s+(?:public\\.)?mentor_effect(?![a-z0-9_])");
    private static final Pattern UPDATE = Pattern.compile("(?i)update\\s+" + TABLE);
    private static final Pattern COPY = Pattern.compile("(?i)\\bcopy\\s+" + TABLE);
    private static final Pattern ENTITY_WRITE = Pattern.compile("(?i:insert\\s+into|update)\\s+MentorEffect\\b");
    private static final Pattern CHANGELOG_WRITE = Pattern.compile(
            "(?i)<(?:insert|update|loadData|loadUpdateData)\\b[^>]*tableName=\"mentor_effect\""
                    + "|<customChange\\b(?:(?!</customChange>).)*mentor_effect",
            Pattern.DOTALL);
    private static final Pattern DO_UPDATE = Pattern.compile("do\\s+update");
    private static final Pattern COPIED_OWNER = Pattern.compile("([a-z_][a-z0-9_]*)\\.owner_kind");
    private static final Pattern OWNER = Pattern.compile("\\bowner_kind\\b");
    private static final Pattern SET_OPERATOR = Pattern.compile("union|intersect|except");

    private record Scan(int inserts, List<String> problems) {}

    @Test
    void shouldWriteMentorEffectRowsOnlyAsPersonalRowsOrWithTheOwnerOfAnExistingEffect() throws IOException {
        var problems = new TreeSet<String>();
        int inserts = 0;
        for (var root : SOURCES) {
            try (Stream<Path> files = Files.walk(root)) {
                for (var file : files.filter(Files::isRegularFile).toList()) {
                    var scan = scan(read(file));
                    inserts += scan.inserts();
                    scan.problems().forEach(problem -> problems.add(file + ": " + problem));
                }
            }
        }

        assertThat(inserts)
                .as("inserts into mentor_effect found in production sources")
                .isPositive();
        assertThat(problems)
                .as("a writer of team-owned mentor effects extends the erasure's retract wait first (class javadoc)")
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "INSERT INTO mentor_effect (id, owner_kind) VALUES (:id, 'TEAM')",
                "INSERT INTO mentor_effect (id, owner_kind) VALUES (:id, :ownerKind)",
                "INSERT INTO mentor_effect (id, owner_kind) VALUES (:a, 'PERSONAL'), (:b, 'TEAM')",
                "INSERT INTO mentor_effect (id, owner_kind) SELECT :a, 'PERSONAL' FROM mentor_effect o"
                        + " UNION ALL SELECT :b, 'TEAM' FROM team t",
                "INSERT INTO mentor_effect (id, owner_kind) SELECT :id, t.owner_kind FROM team t",
                "INSERT INTO mentor_effect (id) VALUES (:id)",
                "INSERT INTO mentor_effect (id, owner_kind) VALUES (:id, 'PERSONAL')"
                        + " ON CONFLICT (id) DO UPDATE SET owner_kind = EXCLUDED.owner_kind",
                "INSERT INTO \"mentor_effect\" (id, owner_kind) VALUES (:id, 'TEAM')",
                "INSERT INTO public.mentor_effect (id, \"owner_kind\") VALUES (:id, 'TEAM')",
                "UPDATE mentor_effect SET owner_kind = 'TEAM' WHERE id = :id",
                "UPDATE mentor_effect SET (outcome, owner_kind) = ('DONE', 'TEAM') WHERE id = :id",
                "COPY mentor_effect (id, owner_kind) FROM STDIN",
                "update MentorEffect e set e.ownerKind = :kind where e.id = :id",
                "<insert tableName=\"mentor_effect\"><column name=\"owner_kind\" value=\"TEAM\"/></insert>",
                "<customChange class=\"x.Fill\"><param name=\"table\" value=\"mentor_effect\"/></customChange>",
            })
    void shouldTripOnATeamOwnerOrAWriteItCannotRead(String source) {
        assertThat(scan(source).problems()).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "INSERT INTO mentor_effect (id, owner_kind) VALUES (:id, 'PERSONAL')",
                "INSERT INTO mentor_effect (id, \"owner_kind\") VALUES (:id, 'PERSONAL')",
                "INSERT INTO mentor_effect (id, note, owner_kind) VALUES (:id, 'one; two', 'PERSONAL');",
                "INSERT INTO mentor_effect (id, owner_kind) VALUES (:a, 'PERSONAL'), (:b, 'PERSONAL') RETURNING id",
                "INSERT INTO mentor_effect (id, owner_kind) SELECT :id, o.owner_kind FROM mentor_effect o"
                        + " WHERE o.id = :original",
                "INSERT INTO mentor_effect (id, owner_kind) VALUES (:id, 'PERSONAL')"
                        + " ON CONFLICT (id) DO UPDATE SET outcome = EXCLUDED.outcome"
                        + " WHERE mentor_effect.owner_kind = 'PERSONAL'",
                "UPDATE mentor_effect SET outcome = 'REFUSED' WHERE id = :id AND owner_kind = :ownerKind",
                "SELECT * FROM mentor_effect WHERE owner_kind = 'TEAM'",
                "select e from MentorEffect e where e.ownerKind = :kind",
                "<sql>CREATE INDEX mentor_effect_owner ON mentor_effect (owner_kind)</sql>",
            })
    void shouldPassAPersonalWriteACopiedOwnerOrARead(String source) {
        assertThat(scan(source).problems()).isEmpty();
    }

    /** The JPA path cannot write the owner: no production code creates a mentor effect or sets one of its fields. */
    @Test
    void shouldCreateAndChangeMentorEffectsOnlyThroughTheirSql() {
        var writes = new TreeSet<String>();
        for (var type : classes) {
            type.getConstructorCallsFromSelf().stream()
                    .filter(call -> call.getTargetOwner().isEquivalentTo(MentorEffect.class))
                    .forEach(call -> writes.add(call.getOrigin().getFullName() + " creates a MentorEffect"));
            type.getFieldAccessesFromSelf().stream()
                    .filter(access -> access.getTarget().getOwner().isEquivalentTo(MentorEffect.class))
                    .filter(access -> access.getAccessType() == JavaFieldAccess.AccessType.SET)
                    .forEach(access -> writes.add(access.getOrigin().getFullName() + " sets "
                            + access.getTarget().getName()));
        }

        assertThat(writes).isEmpty();
    }

    /** The writes of mentor_effect in one source text, and what is wrong with each. */
    private static Scan scan(String text) {
        var problems = new ArrayList<String>();
        int inserts = 0;
        var insert = INSERT.matcher(text);
        while (insert.find()) {
            inserts++;
            String problem = ownerProblem(unquoted(statement(text, insert.start())));
            if (problem != null) problems.add("an insert into mentor_effect " + problem);
        }
        var update = UPDATE.matcher(text);
        while (update.find())
            if (setsOwner(unquoted(statement(text, update.start()))))
                problems.add("an update of mentor_effect sets owner_kind");
        if (COPY.matcher(text).find()) problems.add("a COPY writes rows of mentor_effect");
        if (ENTITY_WRITE.matcher(text).find()) problems.add("a query writes MentorEffect entities");
        if (CHANGELOG_WRITE.matcher(text).find()) problems.add("a changelog change writes rows of mentor_effect");
        return new Scan(inserts, problems);
    }

    /**
     * The problem with an insert's owner, or null when every row it writes is personal or copies an existing effect's
     * owner.
     */
    private static @Nullable String ownerProblem(String insert) {
        var head = UNQUOTED_INSERT.matcher(insert);
        if (!head.lookingAt()) return "names its table in a way it cannot read";
        int open = insert.indexOf('(', head.end());
        int close = closing(insert, open);
        if (close < 0) return "has no column list it can be read by";
        var columns = split(insert.substring(open + 1, close));
        int owner = columns.indexOf("owner_kind");
        if (owner < 0) return "writes no owner_kind";
        String rest = insert.substring(close + 1).strip();
        String lower = rest.toLowerCase(Locale.ROOT);
        String tail;
        if (lower.startsWith("values")) {
            int at = "values".length();
            while (true) {
                int rowOpen = rest.indexOf('(', at);
                if (rowOpen < 0 || !rest.substring(at, rowOpen).isBlank()) return "has no value list it can be read by";
                int rowClose = closing(rest, rowOpen);
                if (rowClose < 0) return "has no value list it can be read by";
                String problem = rowProblem(split(rest.substring(rowOpen + 1, rowClose)), columns.size(), owner, "");
                if (problem != null) return problem;
                at = rowClose + 1;
                String next = rest.substring(at).stripLeading();
                if (!next.startsWith(",")) break;
                at = rest.length() - next.length() + 1;
            }
            tail = lower.substring(at).strip();
        } else if (lower.startsWith("select")) {
            int conflict = topLevel(lower, Pattern.compile("on\\s+conflict"), 0);
            String query = conflict < 0 ? lower : lower.substring(0, conflict);
            if (topLevel(query, SET_OPERATOR, 0) >= 0) return "combines selects, which it cannot read";
            int from = topLevel(query, Pattern.compile("from"), 0);
            if (from < 0) return "selects from no table";
            String problem = rowProblem(
                    split(rest.substring("select".length(), from)),
                    columns.size(),
                    owner,
                    rest.substring(from + "from".length(), query.length()).strip());
            if (problem != null) return problem;
            tail = conflict < 0 ? "" : lower.substring(conflict);
        } else return "neither lists nor selects its values";
        if (tail.isEmpty() || tail.startsWith("returning")) return null;
        if (!tail.startsWith("on")) return "has text after its rows it cannot read";
        var update = DO_UPDATE.matcher(tail);
        return update.find() && setsOwner(tail.substring(update.end())) ? "sets owner_kind on conflict" : null;
    }

    /** The problem with one written row, or null when it is personal or copies the owner from {@code from}. */
    private static @Nullable String rowProblem(List<String> values, int columns, int owner, String from) {
        if (values.size() != columns) return "lists " + values.size() + " values for " + columns + " columns";
        String expression = values.get(owner);
        if (expression.equals("'PERSONAL'")) return null;
        var copied = COPIED_OWNER.matcher(expression);
        if (copied.matches()
                && Pattern.compile("(?i)^(?:public\\.)?mentor_effect\\s+(?:as\\s+)?" + copied.group(1) + "\\b")
                        .matcher(from)
                        .find()) return null;
        return "writes owner_kind as " + expression;
    }

    /** Whether an update's SET list, before its WHERE, FROM or RETURNING, names owner_kind. */
    private static boolean setsOwner(String update) {
        String lower = update.toLowerCase(Locale.ROOT);
        var set = Pattern.compile("\\bset\\b").matcher(lower);
        if (!set.find()) return false;
        int end = topLevel(lower, Pattern.compile("where|from|returning"), set.end());
        return OWNER.matcher(lower.substring(set.end(), end < 0 ? lower.length() : end))
                .find();
    }

    /**
     * The statement from {@code start} to its semicolon outside a string literal, or to the end of its text block or
     * changelog {@code sql} element, whichever comes first.
     */
    private static String statement(String text, int start) {
        int end = text.length();
        for (String stop : List.of("\"\"\"", "</sql>")) {
            int at = text.indexOf(stop, start);
            if (at >= 0) end = Math.min(end, at);
        }
        boolean quoted = false;
        for (int i = start; i < end; i++) {
            char c = text.charAt(i);
            if (c == '\'') quoted = !quoted;
            else if (!quoted && c == ';') return text.substring(start, i);
        }
        return text.substring(start, end);
    }

    /** The SQL without identifier quotes, also as an escaped Java string spells them. */
    private static String unquoted(String sql) {
        return sql.replace("\\\"", "").replace("\"", "");
    }

    /** The index of the parenthesis that closes the one at {@code open}, or -1. */
    private static int closing(String text, int open) {
        if (open < 0) return -1;
        int depth = 0;
        boolean quoted = false;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\'') quoted = !quoted;
            else if (!quoted && c == '(') depth++;
            else if (!quoted && c == ')' && --depth == 0) return i;
        }
        return -1;
    }

    /** The index of the first whole word that {@code word} matches outside parentheses and quotes, or -1. */
    private static int topLevel(String lower, Pattern word, int from) {
        int depth = 0;
        boolean quoted = false;
        for (int i = from; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c == '\'') quoted = !quoted;
            else if (!quoted && c == '(') depth++;
            else if (!quoted && c == ')') depth--;
            else if (!quoted && depth == 0 && (i == 0 || !wordChar(lower.charAt(i - 1)))) {
                var match = word.matcher(lower).region(i, lower.length());
                if (match.lookingAt() && (match.end() == lower.length() || !wordChar(lower.charAt(match.end()))))
                    return i;
            }
        }
        return -1;
    }

    private static boolean wordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /** The comma-separated items outside parentheses and quotes, each stripped. */
    private static List<String> split(String list) {
        var items = new ArrayList<String>();
        int depth = 0;
        boolean quoted = false;
        int from = 0;
        for (int i = 0; i < list.length(); i++) {
            char c = list.charAt(i);
            if (c == '\'') quoted = !quoted;
            else if (!quoted && (c == '(' || c == '{')) depth++;
            else if (!quoted && (c == ')' || c == '}')) depth--;
            else if (!quoted && depth == 0 && c == ',') {
                items.add(list.substring(from, i).strip());
                from = i + 1;
            }
        }
        items.add(list.substring(from).strip());
        return items;
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException | UncheckedIOException binary) {
            return "";
        }
    }
}
