package de.tum.cit.aet.hephaestus.learning.catalog;

import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeConflictDTO;
import de.tum.cit.aet.hephaestus.learning.version.dto.PracticeFileSizeDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.DateTimeSchema;
import io.swagger.v3.oas.models.media.Schema;
import java.util.List;
import java.util.Objects;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.stereotype.Component;

/**
 * Adds the members of {@link PracticesControllerAdvice} that hold objects to the problems of the API description. No
 * operation returns these types, so the description would not have them. A component runs before the beans of
 * {@code OpenAPIConfiguration}, which give every type its public name.
 */
@Component
@ConditionalOnServerRole
class PracticeProblemSchemas implements OpenApiCustomizer {
    /** The API description has the version that springdoc writes without a setting. */
    private static final boolean OPENAPI_31 = true;

    @Override
    public void customise(OpenAPI openApi) {
        var schemas = openApi.getComponents().getSchemas();
        var converters = ModelConverters.getInstance(OPENAPI_31);
        for (var type : List.of(AccountRefDTO.class, PracticeConflictDTO.class, PracticeFileSizeDTO.class))
            converters.readAll(type).forEach(schemas::putIfAbsent);
        Schema<?> problem =
                Objects.requireNonNull(schemas.get("ProblemDetail"), "The API description has no ProblemDetail");
        problem.addProperty(
                "conflicts",
                listOf(PracticeConflictDTO.class).description("The practices that changed after the client read them"));
        problem.addProperty(
                "largestFiles",
                listOf(PracticeFileSizeDTO.class)
                        .description("The largest files of a practice that is too large, the largest first"));
        problem.addProperty("updatedBy", ref(AccountRefDTO.class).description("Who changed the draft last"));
        problem.addProperty("updatedAt", new DateTimeSchema().description("When the draft changed last"));
    }

    private static Schema<?> listOf(Class<?> type) {
        return new ArraySchema().items(ref(type));
    }

    private static Schema<?> ref(Class<?> type) {
        return new Schema<>().$ref("#/components/schemas/" + type.getSimpleName());
    }
}
