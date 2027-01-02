package de.tum.cit.aet.hephaestus.learning.version;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.platform.web.ClosedPracticeInput;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "version", propagate = false)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AppliesWhenClause(
        @Nullable List<String> changedPath,
        @Nullable List<String> diffContains,
        @Nullable String hasItems,
        @Nullable Boolean merged)
        implements ClosedPracticeInput {
    public AppliesWhenClause {
        if ((changedPath == null ? 0 : 1)
                        + (diffContains == null ? 0 : 1)
                        + (hasItems == null ? 0 : 1)
                        + (merged == null ? 0 : 1)
                != 1) {
            throw new InvalidInputException("Choose one kind of condition.");
        }
        if (Boolean.FALSE.equals(merged)) {
            throw new InvalidInputException("A merged condition can only require that the work merged.");
        }
        if (changedPath != null) {
            changedPath = canonical(changedPath);
            changedPath.forEach(AppliesWhenClause::validatePath);
        }
        if (diffContains != null) diffContains = canonical(diffContains);
        if (hasItems != null && (hasItems.isBlank() || hasItems.length() > 4096)) {
            throw new InvalidInputException("Name the collection this condition reads.");
        }
    }

    private static List<String> canonical(List<String> values) {
        if (values.isEmpty()
                || values.size() > 100
                || values.stream().anyMatch(v -> v.isBlank() || v.length() > 200)
                || values.size() != Set.copyOf(values).size()) {
            throw new InvalidInputException("Use 1 to 100 distinct condition values, each with 1 to 200 characters.");
        }
        return values.stream().sorted().toList();
    }

    private static void validatePath(String value) {
        if (value.isBlank()
                || value.length() > 512
                || value.startsWith("/")
                || value.matches("^[A-Za-z]:.*")
                || value.contains("\\")
                || value.indexOf(0) >= 0
                || value.contains("{")
                || value.contains("}")) {
            throw new InvalidInputException("Use a relative path without brace expansion.");
        }
        for (String part : value.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.equals(".git")) {
                throw new InvalidInputException("Paths cannot contain empty, dot, parent or .git components.");
            }
        }
    }
}
