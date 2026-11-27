package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;

/**
 * A team question keeps its member's account, so a query that selects, locks, counts or changes the mentor's person
 * rows by account must also name the owner kind. Otherwise a personal claim, count or fence would take a team's row.
 */
class MentorOwnerKindArchitectureTest extends HephaestusArchitectureTest {
    private static final Pattern OWNED_TABLE = Pattern.compile(
            "\\b(?:from|join|update)\\s+(?:public\\.)?mentor_(?:attempt|request|event)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern OWNER_KIND = Pattern.compile("\\bowner_kind\\b", Pattern.CASE_INSENSITIVE);

    @Test
    void shouldNameTheOwnerKindInEveryQueryOfTheMentorsOwnedRows() {
        var unkeyed = classes.stream()
                .filter(type -> type.getPackageName().startsWith("de.tum.cit.aet.hephaestus.mentor"))
                .filter(type -> type.isAssignableTo(Repository.class))
                .flatMap(type -> type.getMethods().stream())
                .flatMap(method -> SourceSql.annotationSql(method, false).stream()
                        .filter(sql -> OWNED_TABLE.matcher(sql).find())
                        .filter(sql -> !OWNER_KIND.matcher(sql).find())
                        .map(sql -> method.getFullName() + " runs " + sql))
                .toList();
        assertThat(unkeyed).as("Name owner_kind beside account_id").isEmpty();
    }
}
