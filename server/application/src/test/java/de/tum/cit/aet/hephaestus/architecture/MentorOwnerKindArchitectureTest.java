package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;

/**
 * The mentor's rows of a person, a board and a work place share their tables, so a query that selects, locks, counts or
 * changes them must name the owner kind. Otherwise a personal claim, count or fence could take another owner's row.
 * Each table that a statement names needs its own predicate: through its alias, or bare when it has none.
 */
class MentorOwnerKindArchitectureTest extends HephaestusArchitectureTest {
    private static final Pattern OWNED_TABLE = Pattern.compile(
            "\\b(?:from|join|update)\\s+(?:public\\.)?(mentor_(?:attempt|attempt_basis|attempt_basis_edge|effect|request|event|source))\\b"
                    + "(?:\\s+(?:as\\s+)?([a-z_]\\w*))?",
            Pattern.CASE_INSENSITIVE);
    /** A word after the table that starts the next clause, not an alias. */
    private static final Set<String> CLAUSES = Set.of(
            "where",
            "set",
            "on",
            "for",
            "join",
            "left",
            "right",
            "inner",
            "outer",
            "full",
            "cross",
            "natural",
            "using",
            "order",
            "group",
            "limit",
            "offset",
            "returning",
            "union",
            "having",
            "window");

    private static final Pattern BARE_OWNER_KIND =
            Pattern.compile("(?<!\\.)\\bowner_kind\\b", Pattern.CASE_INSENSITIVE);

    @Test
    void shouldNameTheOwnerKindOfEveryMentorTableThatAQueryNames() {
        var unkeyed = classes.stream()
                .filter(type -> type.getPackageName().startsWith("de.tum.cit.aet.hephaestus.mentor"))
                .filter(type -> type.isAssignableTo(Repository.class))
                .flatMap(type -> type.getMethods().stream())
                .flatMap(method -> SourceSql.annotationSql(method, false).stream()
                        .flatMap(sql -> unkeyedTables(sql).map(table -> method.getFullName() + " names " + table)))
                .toList();
        assertThat(unkeyed)
                .as("Name owner_kind beside account_id, once per table")
                .isEmpty();
    }

    private static Stream<String> unkeyedTables(String sql) {
        return OWNED_TABLE.matcher(sql).results().flatMap(reference -> {
            String alias = reference.group(2);
            boolean unaliased = alias == null || CLAUSES.contains(alias.toLowerCase(Locale.ROOT));
            boolean named = unaliased
                    ? BARE_OWNER_KIND.matcher(sql).find()
                    : Pattern.compile("\\b" + Pattern.quote(alias) + "\\.owner_kind\\b", Pattern.CASE_INSENSITIVE)
                            .matcher(sql)
                            .find();
            return named ? Stream.empty() : Stream.of(reference.group(1) + (alias == null ? "" : " " + alias));
        });
    }
}
