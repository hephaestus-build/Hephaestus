package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.media.Schema;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.validation.beanvalidation.SpringConstraintValidatorFactory;
import tools.jackson.databind.json.JsonMapper;

/** The API description of a new workspace asks for the same fields as the server. */
class CreateWorkspaceRequestTest extends BaseUnitTest {
    private static final Set<String> REQUIRED =
            Set.of("workspaceSlug", "displayName", "accountLogin", "kind", "accessToken");

    @Test
    void shouldRequireTheSameFieldsInTheDescriptionAndOnTheServer() {
        Schema<?> schema = ModelConverters.getInstance()
                .resolveAsResolvedSchema(new AnnotatedType(CreateWorkspaceRequestDTO.class))
                .schema;
        var empty = JsonMapper.builder().build().readValue("{}", CreateWorkspaceRequestDTO.class);

        assertThat(schema.getRequired()).containsExactlyInAnyOrderElementsOf(REQUIRED);
        try (var validator = new LocalValidatorFactoryBean()) {
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("endpoints", mock(ScmServerEndpointPolicy.class));
            validator.setConstraintValidatorFactory(new SpringConstraintValidatorFactory(beans));
            validator.afterPropertiesSet();
            var refused = validator.validate(empty).stream()
                    .map(violation -> violation.getPropertyPath().toString())
                    .filter(field -> !field.equals("kindSupported"))
                    .collect(Collectors.toSet());
            assertThat(refused).isEqualTo(REQUIRED);
        }
    }
}
