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
 */
class MentorTeamEffectTripwireTest extends HephaestusArchitectureTest {
    private static final List<Path> SOURCES = List.of(Path.of("src/main/java"), Path.of("src/main/resources"));
    private static final Pattern INSERT = Pattern.compile("(?i)insert\\s+into\\s+(?:public\\.)?mentor_effect\\b");
    private static final Pattern UPDATE = Pattern.compile("(?i)update\\s+(?:public\\.)?mentor_effect\\b");
    private static final Pattern CHANGELOG_WRITE =
            Pattern.compile("(?i)<(?:insert|update|loadData|loadUpdateData)\\b[^>]*tableName=\"mentor_effect\"");
    private static final Pattern COPIED_OWNER = Pattern.compile("([a-z_][a-z0-9_]*)\\.owner_kind");

    @Test
    void shouldWriteMentorEffectRowsOnlyAsPersonalRowsOrWithTheOwnerOfAnExistingEffect() throws IOException {
        var problems = new TreeSet<String>();
        int inserts = 0;
        for (var root : SOURCES) {
            try (Stream<Path> files = Files.walk(root)) {
                for (var file : files.filter(Files::isRegularFile).toList()) {
                    String text = read(file);
                    var insert = INSERT.matcher(text);
                    while (insert.find()) {
                        inserts++;
                        String problem = ownerProblem(statement(text, insert.start()), insert.end() - insert.start());
                        if (problem != null) problems.add(file + ": an insert into mentor_effect " + problem);
                    }
                    var update = UPDATE.matcher(text);
                    while (update.find())
                        if (setsOwner(statement(text, update.start())))
                            problems.add(file + ": an update of mentor_effect sets owner_kind");
                    if (CHANGELOG_WRITE.matcher(text).find())
                        problems.add(file + ": a changelog change writes rows of mentor_effect");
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

    /** The problem with an insert's owner, or null when it writes a personal row or copies an existing effect's owner. */
    private static @Nullable String ownerProblem(String insert, int head) {
        int open = insert.indexOf('(', head);
        int close = closing(insert, open);
        if (close < 0) return "has no column list it can be read by";
        var columns = split(insert.substring(open + 1, close));
        int owner = columns.indexOf("owner_kind");
        if (owner < 0) return "writes no owner_kind";
        String rest = insert.substring(close + 1).strip();
        String lower = rest.toLowerCase(Locale.ROOT);
        List<String> values;
        String from = "";
        if (lower.startsWith("values")) {
            int valuesOpen = rest.indexOf('(');
            int valuesClose = closing(rest, valuesOpen);
            if (valuesClose < 0) return "has no value list it can be read by";
            values = split(rest.substring(valuesOpen + 1, valuesClose));
        } else if (lower.startsWith("select")) {
            int fromAt = topLevelFrom(lower);
            if (fromAt < 0) return "selects from no table";
            values = split(rest.substring("select".length(), fromAt));
            from = rest.substring(fromAt + "from".length()).strip();
        } else return "neither lists nor selects its values";
        if (values.size() != columns.size())
            return "lists " + values.size() + " values for " + columns.size() + " columns";
        String expression = values.get(owner);
        if (expression.equals("'PERSONAL'")) return null;
        var copied = COPIED_OWNER.matcher(expression);
        if (copied.matches()
                && Pattern.compile("(?i)^(?:public\\.)?mentor_effect\\s+(?:as\\s+)?" + copied.group(1) + "\\b")
                        .matcher(from)
                        .find()) return null;
        return "writes owner_kind as " + expression;
    }

    /** Whether an update's SET clause, before its WHERE, assigns owner_kind. */
    private static boolean setsOwner(String update) {
        String lower = update.toLowerCase(Locale.ROOT);
        int set = lower.indexOf(" set ");
        if (set < 0) set = lower.indexOf("\nset ");
        if (set < 0) return false;
        int where = lower.indexOf("where", set);
        String assignments = lower.substring(set, where < 0 ? lower.length() : where);
        return Pattern.compile("\\bowner_kind\\s*=").matcher(assignments).find();
    }

    /** The statement from {@code start} to its semicolon or the end of its text block, whichever comes first. */
    private static String statement(String text, int start) {
        int end = text.length();
        for (String stop : List.of(";", "\"\"\"", "</sql>")) {
            int at = text.indexOf(stop, start);
            if (at >= 0) end = Math.min(end, at);
        }
        return text.substring(start, end);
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

    /** The index of the first FROM outside parentheses and quotes, or -1. */
    private static int topLevelFrom(String lower) {
        int depth = 0;
        boolean quoted = false;
        for (int i = 0; i + 4 < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c == '\'') quoted = !quoted;
            else if (!quoted && c == '(') depth++;
            else if (!quoted && c == ')') depth--;
            else if (!quoted
                    && depth == 0
                    && Character.isWhitespace(c)
                    && lower.startsWith("from", i + 1)
                    && i + 5 < lower.length()
                    && Character.isWhitespace(lower.charAt(i + 5))) return i + 1;
        }
        return -1;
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
