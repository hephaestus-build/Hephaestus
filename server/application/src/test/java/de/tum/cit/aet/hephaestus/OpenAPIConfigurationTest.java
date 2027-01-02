package de.tum.cit.aet.hephaestus;

import static de.tum.cit.aet.hephaestus.platform.web.openapi.NamedEnumModelConverter.OPEN_ENUM_NOTE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.quillroom.QuillroomWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverterContextImpl;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.Discriminator;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class OpenAPIConfigurationTest {
    @Test
    void shouldDescribeAnInstalledToolAsAnExampleOfTheOpenStringKey() {
        List<IntegrationManifest> manifests = List.of(QuillroomWork.quillroomManifest());
        var context =
                new ModelConverterContextImpl(List.of(new OpenAPIConfiguration().integrationKindSchema(manifests)));
        var key = context.resolve(new AnnotatedType(IntegrationKind.class));
        assertThat(key.get$ref()).isEqualTo("#/components/schemas/IntegrationKind");
        Schema<?> schema = Objects.requireNonNull(context.getDefinedModels().get("IntegrationKind"));
        assertThat(schema.getType()).isEqualTo("string");
        assertThat(schema.getEnum()).isNull();
        assertThat(schema.getExamples()).isEqualTo(List.of("QUILLROOM"));
    }

    @Test
    void shouldDescribeProblemExtensionsAtTheTopLevel() {
        var problem = objectWithFields("detail", "instance", "status", "title", "type", "properties");
        var api = api(new Components().addSchemas("ProblemDetail", problem), responseOperation("ProblemDetail"));

        new OpenAPIConfiguration().schemaCustomizer("test").customise(api);

        assertThat(problem.getProperties()).containsKeys("detail", "requestId").doesNotContainKey("properties");
        // The extension members are listed: `additionalProperties: true` breaks OpenAPI Generator's Kotlin client.
        assertThat(problem.getAdditionalProperties()).isNull();
        assertThat(problem.getProperties()).containsKeys("errors", "maxAgeSeconds", "withheldReason");
        assertThat(Objects.requireNonNull(problem.getProperties().get("instance"))
                        .getFormat())
                .isEqualTo("uri-reference");
        // Spring leaves out `type` for about:blank, and always writes `title` and `status`.
        assertThat(problem.getRequired()).containsExactly("status", "title");
    }

    @Test
    void shouldPublishEveryProblemTypeAsAnOpenEnumThatTheTypeMemberNames() {
        var problem = objectWithFields("type");
        var api = api(new Components().addSchemas("ProblemDetail", problem), responseOperation("ProblemDetail"));

        new OpenAPIConfiguration().schemaCustomizer("test").customise(api);

        assertThat(Objects.requireNonNull(problem.getProperties().get("type")).get$ref())
                .isEqualTo("#/components/schemas/ProblemType");
        Schema<?> type = Objects.requireNonNull(api.getComponents().getSchemas().get("ProblemType"));
        assertThat(type.getEnum()).isNull();
        assertThat(type.getFormat()).isEqualTo("uri-reference");
        assertThat(type.getDescription()).startsWith(OPEN_ENUM_NOTE);
        List<Object> examples = List.copyOf(type.getExamples());
        assertThat(examples)
                .startsWith("about:blank")
                .contains(
                        "https://docs.hephaestus.build/contributor/api-error-handling#step-up-required",
                        "https://docs.hephaestus.build/contributor/api-error-handling#csrf-token-rejected")
                .hasSize(ProblemType.values().length + 1);
    }

    @Test
    void shouldAnswerEveryErrorOfEveryOperationWithAProblem() {
        var listed = responseOperation("ProblemDetail");
        listed.getResponses()
                .addApiResponse("409", errorResponse("application/json", "ProblemDetail"))
                .addApiResponse("404", new ApiResponse().description("Not found"))
                .addApiResponse("400", errorResponse("application/json", "OAuthError"));
        var api = api(new Components().addSchemas("ProblemDetail", objectWithFields("type")), listed);

        new OpenAPIConfiguration().schemaCustomizer("test").customise(api);

        var responses = listed.getResponses();
        // `default` would also claim the redirects, so the ranges cover the statuses that an operation does not list.
        assertThat(responses).containsOnlyKeys("200", "400", "404", "409", "4XX", "5XX");
        assertThat(Objects.requireNonNull(responses.get("200")).getContent()).containsOnlyKeys("application/json");
        for (String code : List.of("404", "409", "4XX", "5XX")) {
            var content = Objects.requireNonNull(responses.get(code)).getContent();
            assertThat(content).containsOnlyKeys("application/problem+json");
            assertThat(Objects.requireNonNull(content.get("application/problem+json"))
                            .getSchema()
                            .get$ref())
                    .isEqualTo("#/components/schemas/ProblemDetail");
        }
        // An error body that the operation declares itself stays.
        assertThat(Objects.requireNonNull(Objects.requireNonNull(responses.get("400"))
                                .getContent()
                                .get("application/json"))
                        .getSchema()
                        .get$ref())
                .isEqualTo("#/components/schemas/OAuthError");
    }

    @Test
    void shouldDeclareTheAnswersOfAMissingAndAStaleTagForEachWriteThatTakesIfMatch() {
        var guarded = responseOperation("ProblemDetail").addParametersItem(new Parameter().name("If-Match"));
        guarded.getResponses().addApiResponse("412", new ApiResponse().description("The statement changed"));
        var open = responseOperation("ProblemDetail").addParametersItem(new Parameter().name("revision"));
        var api = api(new Components().addSchemas("ProblemDetail", objectWithFields("type")), guarded);
        api.getPaths().addPathItem("/open", new PathItem().get(open));

        new OpenAPIConfiguration().schemaCustomizer("test").customise(api);

        assertThat(guarded.getResponses()).containsOnlyKeys("200", "412", "428", "4XX", "5XX");
        assertThat(Objects.requireNonNull(guarded.getResponses().get("412")).getDescription())
                .isEqualTo("The statement changed");
        assertThat(Objects.requireNonNull(guarded.getResponses().get("428")).getContent())
                .containsOnlyKeys("application/problem+json");
        assertThat(open.getResponses()).containsOnlyKeys("200", "4XX", "5XX");
    }

    private static ApiResponse errorResponse(String media, String schema) {
        return new ApiResponse()
                .description("Refused")
                .content(new Content()
                        .addMediaType(
                                media, new MediaType().schema(new Schema<>().$ref("#/components/schemas/" + schema))));
    }

    @Test
    void shouldKeepResponseAndAuthoredSchemaIdentitiesWhenTheirTrimmedNamesCollide() {
        Schema<Object> authored = new Schema<>();
        authored.addProperty("goingWell", new Schema<>().type("string"));
        Schema<Object> response = new Schema<>();
        response.addProperty("practiceSlug", new Schema<>().type("string"));
        response.addProperty("origin", new Schema<>().$ref("#/components/schemas/ProviderOrigin"));
        Schema<Object> definition = new Schema<>();
        definition.addProperty("guidance", new Schema<>().$ref("#/components/schemas/PracticeGuidance"));
        Operation operation = responseOperation("PracticeGuidanceDTO");
        OpenAPI api = api(
                new Components()
                        .addSchemas("PracticeGuidance", authored)
                        .addSchemas("PracticeGuidanceDTO", response)
                        .addSchemas("WorkspaceReviewScope", definition)
                        .addSchemas("ProviderOrigin", objectWithFields("provider")),
                operation);

        new OpenAPIConfiguration().schemaCustomizer("test").customise(api);

        assertThat(api.getComponents().getSchemas()).containsKeys("PracticeGuidance", "PracticeGuidanceDTO");
        Schema<?> authoredResponse =
                Objects.requireNonNull(api.getComponents().getSchemas().get("PracticeGuidance"));
        Schema<?> guidanceResponse =
                Objects.requireNonNull(api.getComponents().getSchemas().get("PracticeGuidanceDTO"));
        assertThat(authoredResponse.getProperties()).containsKey("goingWell").doesNotContainKey("practiceSlug");
        assertThat(guidanceResponse.getProperties()).containsKey("practiceSlug").doesNotContainKey("goingWell");
        assertThat(responseSchema(operation).get$ref()).isEqualTo("#/components/schemas/PracticeGuidanceDTO");
        Schema<?> identity =
                Objects.requireNonNull(api.getComponents().getSchemas().get("ProviderOrigin"));
        Schema<?> provider = Objects.requireNonNull(identity.getProperties().get("provider"));
        assertThat(provider.getEnum()).isNull();
        assertThat(provider.getExamples())
                .isEqualTo(Stream.of(IdentityProviderType.values())
                        .map(IdentityProviderType::name)
                        .toList());
    }

    @Test
    void shouldDeclareCanonicalItemIdsAndKeepQueryParametersOptional() {
        Operation operation = responseOperation("PageDTO");
        operation.addParametersItem(new Parameter().name("size").in("query").required(false));
        operation.addParametersItem(new Parameter()
                .name("itemId")
                .in("query")
                .required(false)
                .schema(new Schema<>().type("integer").format("int64")));
        OpenAPI api = api(new Components().addSchemas("PageDTO", objectWithFields("content")), operation);

        new OpenAPIConfiguration().schemaCustomizer("test").customise(api);
        assertThat(Objects.requireNonNull(operation.getParameters()).getFirst().getRequired())
                .isFalse();
        assertThat(operation.getParameters().get(1).getSchema().getType()).isEqualTo("string");
        assertThat(operation.getParameters().get(1).getRequired()).isFalse();
        assertThat(responseSchema(operation).get$ref()).isEqualTo("#/components/schemas/Page");
    }

    @Test
    void shouldPublishFiniteConcreteAlternativesForDiscriminatedUnions() {
        Schema<Object> union = objectWithFields("item");
        union.addRequiredItem("item");
        union.setDiscriminator(new Discriminator().propertyName("status"));
        union.addOneOfItem(new Schema<>().$ref("#/components/schemas/JudgedReportItemDTO"));
        Schema<Object> child = new Schema<>();
        child.addAllOfItem(new Schema<>().$ref("#/components/schemas/ReportItemDTO"));
        Schema<Object> fields = objectWithFields("status", "result");
        Schema<String> status = new Schema<>();
        status.addEnumItemObject("JUDGED");
        fields.addProperty("status", status);
        child.addAllOfItem(fields);
        OpenAPI api = api(
                new Components().addSchemas("ReportItemDTO", union).addSchemas("JudgedReportItemDTO", child),
                responseOperation("ReportItemDTO"));

        new OpenAPIConfiguration().schemaCustomizer("test").customise(api);

        assertThat(union.getOneOf())
                .singleElement()
                .satisfies(branch -> assertThat(branch.get$ref()).isEqualTo("#/components/schemas/JudgedReportItem"));
        assertThat(child.getAllOf()).singleElement().satisfies(branch -> {
            assertThat(branch.get$ref()).isNull();
            Schema<?> concrete = branch;
            assertThat(concrete.getProperties()).containsKeys("status", "result");
        });
        assertThat(child.getProperties()).containsKey("item");
        assertThat(child.getRequired()).contains("item");
    }

    @Test
    void shouldListEachOperationTagOnceWithItsOneDescription() {
        var account = new Operation().tags(List.of("Account"));
        // The operation carries the stripped name; springdoc's tag list keeps the controller suffix.
        var validation = new Operation().tags(List.of("git-lab-token-validation"));
        var api = new OpenAPI()
                .paths(new Paths()
                        .addPathItem("/user", new PathItem().get(account))
                        .addPathItem("/user/sessions", new PathItem().get(new Operation().tags(List.of("Account"))))
                        .addPathItem("/workspaces/gitlab", new PathItem().get(validation)))
                .tags(List.of(
                        new io.swagger.v3.oas.models.tags.Tag().name("Account").description("The signed-in account"),
                        new io.swagger.v3.oas.models.tags.Tag().name("Account"),
                        new io.swagger.v3.oas.models.tags.Tag()
                                .name("git-lab-token-validation-controller")
                                .description("GitLab checks"),
                        new io.swagger.v3.oas.models.tags.Tag().name("Unused").description("No operation")));

        OpenAPIConfiguration.normalizeTags(api);

        assertThat(api.getTags())
                .extracting(
                        io.swagger.v3.oas.models.tags.Tag::getName, io.swagger.v3.oas.models.tags.Tag::getDescription)
                .containsExactly(
                        tuple("Account", "The signed-in account"), tuple("git-lab-token-validation", "GitLab checks"));
    }

    @Test
    void shouldRefuseATagWithTwoDescriptions() {
        var api = new OpenAPI()
                .paths(new Paths().addPathItem("/user", new PathItem().get(new Operation().tags(List.of("Admin")))))
                .tags(List.of(
                        new io.swagger.v3.oas.models.tags.Tag().name("Admin").description("Instance administration"),
                        new io.swagger.v3.oas.models.tags.Tag().name("Admin").description("Account management")));

        assertThatThrownBy(() -> OpenAPIConfiguration.normalizeTags(api))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Admin");
    }

    @Test
    void shouldKeepAnEnumThatOnlyAQueryParameterReferences() {
        var operation = responseOperation("CheckListDTO")
                .addParametersItem(new Parameter()
                        .name("sort")
                        .in("query")
                        .schema(new Schema<>().$ref("#/components/schemas/CheckSort")));
        var api = api(
                new Components()
                        .addSchemas("CheckListDTO", objectWithFields("practiceSlug"))
                        .addSchemas("CheckSort", new Schema<>().type("string")),
                operation);

        new OpenAPIConfiguration().schemaCustomizer("test").customise(api);

        assertThat(api.getComponents().getSchemas()).containsKeys("CheckList", "CheckSort");
    }

    @Test
    void shouldNotPublishTheWorkspaceContextParameterSchema() {
        var operation = responseOperation("CheckListDTO")
                .addParametersItem(new Parameter()
                        .name("workspaceContext")
                        .in("query")
                        .schema(new Schema<>().$ref("#/components/schemas/WorkspaceContext")));
        var api = api(
                new Components()
                        .addSchemas("CheckListDTO", objectWithFields("practiceSlug"))
                        .addSchemas("WorkspaceContext", objectWithFields("installationId")),
                operation);

        new OpenAPIConfiguration().schemaCustomizer("test").customise(api);

        assertThat(api.getComponents().getSchemas()).containsKey("CheckList").doesNotContainKey("WorkspaceContext");
    }

    @Test
    void shouldRefuseAnEnumThatTakesTheNameOfADto() {
        Schema<Object> state = new Schema<>();
        state.addEnumItemObject("READY");
        var api = api(
                new Components()
                        .addSchemas("SampleStateDTO", objectWithFields("state"))
                        .addSchemas("SampleState", state),
                responseOperation("SampleStateDTO"));

        assertThatThrownBy(() ->
                        new OpenAPIConfiguration().schemaCustomizer("test").customise(api))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SampleState");
    }

    @Test
    void shouldOpenTheEnumsThatAPublicOperationReturnsAndKeepTheClosedOnes() {
        var listed = objectWithFields();
        listed.addProperty("status", new Schema<>().$ref("#/components/schemas/ReviewStatus"));
        listed.addProperty("outcome", new Schema<>().$ref("#/components/schemas/CheckOutcome"));
        var internal = objectWithFields();
        internal.addProperty("state", new Schema<>().$ref("#/components/schemas/QueueState"));
        var api = api(
                new Components()
                        .addSchemas("CheckList", listed)
                        .addSchemas("Internal", internal)
                        .addSchemas("ReviewStatus", enumSchema("RUNNING", "DONE"))
                        .addSchemas("CheckOutcome", enumSchema("MET", "NOT_MET"))
                        .addSchemas("QueueState", enumSchema("WAITING")),
                responseOperation("CheckList"));
        api.getPaths().addPathItem("/internal", new PathItem().get(responseOperation("Internal")));

        OpenAPIConfiguration.openPublicResponseEnums(api, Set.of("GET /practices"));

        Schema<?> status = component(api, "ReviewStatus");
        assertThat(status.getEnum()).isNull();
        List<Object> known = List.copyOf(status.getExamples());
        assertThat(known).containsExactly("RUNNING", "DONE");
        assertThat(status.getDescription()).startsWith(OPEN_ENUM_NOTE);
        assertThat(component(api, "CheckOutcome").getEnum()).isNotNull();
        assertThat(component(api, "QueueState").getEnum()).isNotNull();
    }

    @Test
    void shouldRetainAndOpenCodesReferencedOnlyByPublicResponseHeaders() {
        var state = new Header().schema(new Schema<>().$ref("#/components/schemas/QueueState"));
        var preview = new Header()
                .content(new Content()
                        .addMediaType(
                                "application/json",
                                new MediaType().schema(new Schema<>().$ref("#/components/schemas/PreviewDTO"))));
        var components = new Components()
                .addSchemas("QueueState", enumSchema("WAITING", "DONE"))
                .addSchemas("PreviewDTO", objectWithFields("message"))
                .addHeaders("QueueState", state)
                .addHeaders("Preview", preview)
                .addResponses(
                        "QueueStatus",
                        new ApiResponse()
                                .addHeaderObject("X-Queue-State", new Header().$ref("#/components/headers/QueueState"))
                                .addHeaderObject("X-Preview", new Header().$ref("#/components/headers/Preview")));
        var operation = new Operation()
                .responses(new ApiResponses()
                        .addApiResponse("200", new ApiResponse().$ref("#/components/responses/QueueStatus")));
        var api = new OpenAPI()
                .info(new Info())
                .components(components)
                .paths(new Paths().addPathItem("/admin/configuration-readiness", new PathItem().get(operation)));

        new OpenAPIConfiguration().schemaCustomizer("test").customise(api);

        assertThat(state.getSchema().get$ref()).isEqualTo("#/components/schemas/QueueState");
        Schema<?> result = component(api, "QueueState");
        assertThat(result.getEnum()).isNull();
        List<Object> examples = List.copyOf(result.getExamples());
        assertThat(examples).containsExactly("WAITING", "DONE");
        var previewContent = Objects.requireNonNull(preview.getContent());
        var previewMedia = Objects.requireNonNull(previewContent.get("application/json"));
        Schema<?> previewSchema = Objects.requireNonNull(previewMedia.getSchema());
        assertThat(previewSchema.get$ref()).isEqualTo("#/components/schemas/Preview");
        assertThat(component(api, "Preview").getProperties()).containsOnlyKeys("message");
    }

    private static Schema<?> responseSchema(Operation operation) {
        var response = Objects.requireNonNull(operation.getResponses().get("200"));
        var media = Objects.requireNonNull(response.getContent().get("application/json"));
        return Objects.requireNonNull(media.getSchema());
    }

    private static Schema<?> component(OpenAPI api, String name) {
        Schema<?> schema = api.getComponents().getSchemas().get(name);
        return Objects.requireNonNull(schema);
    }

    private static Schema<Object> enumSchema(String... values) {
        Schema<Object> schema = new Schema<>();
        schema.setType("string");
        for (String value : values) schema.addEnumItemObject(value);
        return schema;
    }

    private static Schema<Object> objectWithFields(String... fields) {
        Schema<Object> object = new Schema<>();
        for (String field : fields) object.addProperty(field, new Schema<>().type("string"));
        return object;
    }

    private static Operation responseOperation(String name) {
        return new Operation()
                .responses(new ApiResponses()
                        .addApiResponse(
                                "200",
                                new ApiResponse()
                                        .content(new Content()
                                                .addMediaType(
                                                        "application/json",
                                                        new MediaType()
                                                                .schema(new Schema<>()
                                                                        .$ref("#/components/schemas/" + name))))));
    }

    private static OpenAPI api(Components components, Operation operation) {
        return new OpenAPI()
                .info(new Info())
                .components(components)
                .paths(new Paths().addPathItem("/practices", new PathItem().get(operation)));
    }
}
