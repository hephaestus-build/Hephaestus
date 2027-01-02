package de.tum.cit.aet.hephaestus.context.connections.connection.oauth;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectFailure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.openapi.NamedEnumModelConverter;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import java.util.Objects;
import java.util.stream.Stream;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.stereotype.Component;

/** Adds {@code callbackError}, the reason code of {@link OAuthCallbackController}, to the problems of the API description. */
@Component
@ConditionalOnServerRole
class CallbackErrorSchema implements OpenApiCustomizer {

    @Override
    public void customise(OpenAPI openApi) {
        var callbackError = new StringSchema();
        callbackError.setDescription("Why a connection did not finish.");
        NamedEnumModelConverter.openWireSchema(
                callbackError,
                Stream.of(ConnectFailure.values()).map(ConnectFailure::code).toList());
        Schema<?> problem = Objects.requireNonNull(
                openApi.getComponents().getSchemas().get("ProblemDetail"), "The API description has no ProblemDetail");
        problem.addProperty("callbackError", callbackError);
    }
}
