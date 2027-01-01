package de.tum.cit.aet.hephaestus.context.connections.connection;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.ConnectFigmaRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.ConnectGitHubRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.ReconnectGitLabRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.ConnectOutlineRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.ConnectSlackRequestDTO;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.media.Schema;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.validation.beanvalidation.SpringConstraintValidatorFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

class CreateConnectionRequestTest extends BaseUnitTest {

    private static final ConnectionRequestConfiguration CONFIGURATION = new ConnectionRequestConfiguration();
    private static final List<ConnectionRequestType> TYPES = List.of(
            new ConnectionRequestType(IntegrationKind.FIGMA, ConnectFigmaRequestDTO.class),
            new ConnectionRequestType(IntegrationKind.OUTLINE, ConnectOutlineRequestDTO.class),
            new ConnectionRequestType(IntegrationKind.SLACK, ConnectSlackRequestDTO.class),
            new ConnectionRequestType(IntegrationKind.GITLAB, ReconnectGitLabRequestDTO.class),
            new ConnectionRequestType(IntegrationKind.GITHUB, ConnectGitHubRequestDTO.class));
    private static final JsonMapper JSON = JsonMapper.builder()
            .addModule(CONFIGURATION.connectionRequestModule(TYPES))
            .build();
    private static final Validator VALIDATOR = validator();

    private static Validator validator() {
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("endpoints", mock(ScmServerEndpointPolicy.class));
        return Validation.byDefaultProvider()
                .configure()
                .constraintValidatorFactory(new SpringConstraintValidatorFactory(beans))
                .buildValidatorFactory()
                .getValidator();
    }

    @Test
    void shouldRequireOneTargetAndAConsistentSelectionForGitLab() {
        var body = new ReconnectGitLabRequestDTO(
                "GITLAB", "token", null, "team/sub", 42L, null, RepositorySelection.SELECTED, List.of(7L));
        assertThat(VALIDATOR.validate(body)).isEmpty();
        assertThat(body.source()).isEqualTo(new CreateConnectionRequest.Source("team/sub", 42L, Set.of(7L)));
        for (var invalid : List.of(
                new ReconnectGitLabRequestDTO("GITLAB", "token", null, null, null, null, null, null),
                new ReconnectGitLabRequestDTO("GITLAB", "token", 1L, "team", null, null, null, null),
                new ReconnectGitLabRequestDTO("GITLAB", "token", null, " ", null, null, null, null),
                new ReconnectGitLabRequestDTO("GITLAB", "token", null, "a".repeat(256), null, null, null, null),
                new ReconnectGitLabRequestDTO("GITLAB", "token", null, "team", -1L, null, null, null),
                new ReconnectGitLabRequestDTO("GITLAB", "token", null, "team", null, null, null, List.of(1L)),
                new ReconnectGitLabRequestDTO(
                        "GITLAB", "token", null, "team", null, null, RepositorySelection.SELECTED, List.of()))) {
            assertThat(VALIDATOR.validate(invalid)).isNotEmpty();
        }
    }

    static Stream<Arguments> publishedExamples() {
        return Stream.of(
                Arguments.of(ConnectGitHubRequestDTO.EXAMPLE, new ConnectGitHubRequestDTO("GITHUB", null, null)),
                Arguments.of(
                        ReconnectGitLabRequestDTO.EXAMPLE, ReconnectGitLabRequestDTO.reconnect("example-token", 99L)),
                Arguments.of(ConnectFigmaRequestDTO.EXAMPLE, new ConnectFigmaRequestDTO("FIGMA")),
                Arguments.of(ConnectSlackRequestDTO.EXAMPLE, new ConnectSlackRequestDTO("SLACK")),
                Arguments.of(
                        ConnectOutlineRequestDTO.EXAMPLE,
                        new ConnectOutlineRequestDTO("OUTLINE", "https://wiki.example.com", "example-token")));
    }

    @ParameterizedTest
    @MethodSource("publishedExamples")
    void shouldAcceptEachPublishedExample(String json, CreateConnectionRequest expected) {
        var body = JSON.readValue(json, CreateConnectionRequest.class);

        assertThat(body).isEqualTo(expected);
        assertThat(VALIDATOR.validate(body)).isEmpty();
        assertThat(body.integration().name()).isEqualTo(expected.kind());
    }

    @Test
    void shouldConnectTheKindOfTheBodyThatWasReadWhenTheJsonNamesTwoKinds() {
        var body = JSON.readValue(
                "{\"kind\":\"GITLAB\",\"kind\":\"OUTLINE\",\"accessToken\":\"example-token\"}",
                CreateConnectionRequest.class);

        assertThat(body).isInstanceOf(ReconnectGitLabRequestDTO.class);
        assertThat(body.integration()).isEqualTo(IntegrationKind.GITLAB);
    }

    @Test
    void shouldRefuseATokenThatIsTooLong() {
        String longest = "t".repeat(512);

        assertThat(VALIDATOR.validate(ReconnectGitLabRequestDTO.reconnect(longest, 99L)))
                .isEmpty();
        assertThat(VALIDATOR.validate(ReconnectGitLabRequestDTO.reconnect(longest + "t", 99L)))
                .hasSize(1);
        assertThat(VALIDATOR.validate(new ConnectOutlineRequestDTO("OUTLINE", "https://wiki.example.com", longest)))
                .isEmpty();
        assertThat(VALIDATOR.validate(
                        new ConnectOutlineRequestDTO("OUTLINE", "https://wiki.example.com", longest + "t")))
                .hasSize(1);
    }

    @Test
    void shouldAcceptGitHubWithoutATokenAndRefuseABlankOrTooLongOne() {
        String longest = "t".repeat(512);

        assertThat(VALIDATOR.validate(new ConnectGitHubRequestDTO("GITHUB", null, null)))
                .isEmpty();
        assertThat(VALIDATOR.validate(new ConnectGitHubRequestDTO("GITHUB", longest, 99L)))
                .isEmpty();
        assertThat(VALIDATOR.validate(new ConnectGitHubRequestDTO("GITHUB", " ", 99L)))
                .hasSize(1);
        assertThat(VALIDATOR.validate(new ConnectGitHubRequestDTO("GITHUB", longest + "t", 99L)))
                .hasSize(1);
    }

    @Test
    void shouldRefuseAnOutlineAddressThatIsTooLong() {
        String longest = "https://" + "a".repeat(504);

        assertThat(VALIDATOR.validate(new ConnectOutlineRequestDTO("OUTLINE", longest, "example-token")))
                .isEmpty();
        assertThat(VALIDATOR.validate(new ConnectOutlineRequestDTO("OUTLINE", longest + "a", "example-token")))
                .hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"kind\":\"UNKNOWN\"}"})
    void shouldRefuseABodyWithoutAKindThatAWorkspaceCanConnect(String json) {
        assertThatThrownBy(() -> JSON.readValue(json, CreateConnectionRequest.class))
                .isInstanceOf(JacksonException.class);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "{\"kind\":\"GITLAB\",\"connectionId\":1} | accessToken",
                "{\"kind\":\"GITLAB\",\"connectionId\":1,\"accessToken\":\" \"} | accessToken",
                "{\"kind\":\"OUTLINE\",\"apiKey\":\"t\"} | serverUrl",
                "{\"kind\":\"OUTLINE\",\"serverUrl\":\"https://wiki.example.com\"} | apiKey"
            })
    void shouldNameTheFieldThatIsMissing(String json, String field) {
        assertThat(VALIDATOR.validate(JSON.readValue(json, CreateConnectionRequest.class)))
                .singleElement()
                .satisfies(violation -> assertThat(violation.getPropertyPath()).hasToString(field));
    }

    @Test
    void shouldPublishOneBodyForEachRegisteredKind() {
        var converters = new ModelConverters(true);
        converters.addConverter(CONFIGURATION.connectionRequestConverter(TYPES));

        var published =
                converters.resolveAsResolvedSchema(new AnnotatedType(CreateConnectionRequest.class).resolveAsRef(true));

        assertThat(published.schema.get$ref()).isEqualTo("#/components/schemas/CreateConnectionRequest");
        Schema<?> union = requireNonNull(published.referencedSchemas.get("CreateConnectionRequest"));
        assertThat(union.getOneOf())
                .extracting(schema -> schema.get$ref())
                .containsExactly(
                        "#/components/schemas/ConnectGitHubRequestDTO",
                        "#/components/schemas/ReconnectGitLabRequestDTO",
                        "#/components/schemas/ConnectSlackRequestDTO",
                        "#/components/schemas/ConnectOutlineRequestDTO",
                        "#/components/schemas/ConnectFigmaRequestDTO");
        assertThat(union.getDiscriminator().getPropertyName()).isEqualTo("kind");
        assertThat(union.getDiscriminator().getMapping())
                .containsEntry("OUTLINE", "#/components/schemas/ConnectOutlineRequestDTO")
                .hasSize(TYPES.size());
        Schema<?> outline = requireNonNull(published.referencedSchemas.get("ConnectOutlineRequestDTO"));
        assertThat(outline.getProperties()).containsOnlyKeys("kind", "serverUrl", "apiKey");
        Schema<?> apiKey = requireNonNull(outline.getProperties().get("apiKey"));
        assertThat(apiKey.getMinLength()).isEqualTo(1);
    }
}
