package de.tum.cit.aet.hephaestus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExportService;
import de.tum.cit.aet.hephaestus.accounts.privacy.web.AccountExportController;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class ApiSuccessStatusContractTest {
    @Test
    void shouldReturnAcceptedWithTheCreatedExportWhenExportIsRequested() throws Exception {
        var exports = mock(AccountExportService.class);
        var export = new AccountExport(42L);
        export.setId(17L);
        when(exports.requestExport(any())).thenReturn(export);
        var urls = new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://heph.example.test")));
        var mvc = MockMvcBuilders.standaloneSetup(new AccountExportController(exports, urls))
                .build();
        var jwt = Jwt.withTokenValue("test")
                .header("alg", "ES256")
                .subject("42")
                .claim("jti", "00000000-0000-0000-0000-000000000042")
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        try {
            mvc.perform(post("/user/exports"))
                    .andExpect(status().isAccepted())
                    .andExpect(header().string("Location", "https://heph.example.test/api/user/exports/17"))
                    .andExpect(jsonPath("$.id").value(17))
                    .andExpect(jsonPath("$.status").value("PENDING"));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @ParameterizedTest
    @CsvSource({
        "/admin/login-providers/{registrationId}, delete, 204, -",
        "/admin/practice-catalog/groups, post, 201, CatalogGroup",
        "/admin/practice-catalog/practices, post, 201, CatalogPractice",
        "/auth/logout, post, 204, -",
        "/mcp/oauth/authorize, get, 302, -",
        "/user, delete, 204, -",
        "/user/exports, post, 202, ExportCreated",
        "/user/sessions, delete, 204, -",
        "/user/sessions/{sessionId}, delete, 204, -",
        "/workspaces/{workspaceSlug}/mcp-grants/{grantId}, delete, 204, -",
        "/workspaces/{workspaceSlug}/practice-trials, post, 202, Trial",
        "/workspaces/{workspaceSlug}/connections/{connectionId}/projects/{nativeId}, delete, 204, -",
        "/workspaces/{workspaceSlug}/connections/{connectionId}/repositories/{nativeId}, delete, 204, -"
    })
    void shouldPublishTheRuntimeStatusAndBodyWhenGeneratingTheApi(
            String path, String method, String code, String schema) throws Exception {
        var responses = publishedResponses(path, method);
        assertThat(responses.has(code)).isTrue();
        assertThat(responses.has("200")).isFalse();
        var response = responses.path(code);
        if (schema.equals("-")) {
            assertThat(response.has("content")).isFalse();
        } else {
            assertThat(response.path("content")
                            .path("application/json")
                            .path("schema")
                            .path("$ref")
                            .asString())
                    .isEqualTo("#/components/schemas/" + schema);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/user/exports/{id}/download", "/user/person-data-deliveries/{id}/download"})
    void shouldPublishADownloadAsAFile(String path) throws Exception {
        var schema = publishedResponses(path, "get")
                .path("200")
                .path("content")
                .path("application/json")
                .path("schema");
        assertThat(schema.path("type").asString()).isEqualTo("string");
        assertThat(schema.path("format").asString()).isEqualTo("binary");
    }

    private static JsonNode publishedResponses(String path, String method) throws IOException {
        Object yaml = new Yaml().load(Files.readString(Path.of("..", "openapi.yaml")));
        return new JsonMapper()
                .valueToTree(yaml)
                .path("paths")
                .path(path)
                .path(method)
                .path("responses");
    }
}
