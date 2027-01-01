package de.tum.cit.aet.hephaestus.context.connections.connection.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectFailure;
import de.tum.cit.aet.hephaestus.platform.web.openapi.NamedEnumModelConverter;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class CallbackErrorSchemaTest extends BaseUnitTest {

    @Test
    void shouldListEveryReasonCodeAsAnOpenEnumOfTheProblem() {
        var problem = new ObjectSchema();
        problem.addProperty("detail", new Schema<>());

        new CallbackErrorSchema()
                .customise(new OpenAPI().components(new Components().addSchemas("ProblemDetail", problem)));

        assertThat(problem.getProperties()).containsOnlyKeys("detail", "callbackError");
        Schema<?> codes = Objects.requireNonNull(problem.getProperties().get("callbackError"));
        assertThat(codes.getEnum()).isNull();
        assertThat(codes.getDescription()).startsWith(NamedEnumModelConverter.OPEN_ENUM_NOTE);
        assertThat(codes.getExamples())
                .map(Object::toString)
                .containsExactlyElementsOf(Stream.of(ConnectFailure.values())
                        .map(ConnectFailure::code)
                        .toList());
    }
}
