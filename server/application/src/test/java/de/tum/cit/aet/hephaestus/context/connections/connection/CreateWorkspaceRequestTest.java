package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.media.Schema;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import tools.jackson.databind.json.JsonMapper;

/** The API description of a new workspace asks for the same fields as the server. */
class CreateWorkspaceRequestTest extends BaseUnitTest {
    private static final Set<String> REQUIRED = Set.of("workspaceSlug", "displayName");

    @Test
    void shouldRequireTheSameFieldsInTheDescriptionAndOnTheServer() {
        Schema<?> schema = ModelConverters.getInstance()
                .resolveAsResolvedSchema(new AnnotatedType(CreateWorkspaceRequestDTO.class))
                .schema;
        var empty = JsonMapper.builder().build().readValue("{}", CreateWorkspaceRequestDTO.class);

        assertThat(schema.getRequired()).containsExactlyInAnyOrderElementsOf(REQUIRED);
        try (var validator = new LocalValidatorFactoryBean()) {
            validator.afterPropertiesSet();
            var refused = validator.validate(empty).stream()
                    .map(violation -> violation.getPropertyPath().toString())
                    .collect(Collectors.toSet());
            assertThat(refused).isEqualTo(REQUIRED);
        }
    }
}
