package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.platform.errors.GlobalControllerAdvice;
import de.tum.cit.aet.hephaestus.platform.security.ScmEgressProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceControllerAdvice;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabTokenValidationRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAvailability;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.validation.beanvalidation.SpringConstraintValidatorFactory;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitLabTokenValidationControllerTest {

    private final GitLabTokenValidationService service = mock(GitLabTokenValidationService.class);
    private final GitLabTokenValidationController controller = new GitLabTokenValidationController(
            service, new WorkspaceProperties(false, null, false, null, WorkspaceProperties.CreationPolicy.ADMIN_ONLY));

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldRefuseANonAdminBeforeAnyGitLabCallWhenOnlyAdminsCreateWorkspaces() {
        var request = new GitLabTokenValidationRequestDTO("glpat-not-real", null, null);

        assertForbidden(() -> controller.validateGitLabToken(request));
        assertForbidden(() -> controller.listGitLabGroups(request, null, null));
        assertForbidden(() -> controller.listGitLabProjects(request, null, null));
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"token-validation", "groups", "projects"})
    void shouldAnswer503WithTheWaitWhenGitLabLimitsUs(String request) throws Exception {
        var endpoints = new ScmServerEndpointPolicy(
                new MockEnvironment(), WebClient.builder(), new ScmEgressProperties(List.of()));
        GitLabCalls gitLab = GitLabCallsFixture.answeredBy(
                mock(SourceCredentials.class),
                _ -> Mono.just(ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS)
                        .header(HttpHeaders.RETRY_AFTER, "90")
                        .build()));
        var limited = new GitLabTokenValidationController(
                new GitLabTokenValidationService(gitLab, new ConfiguredGitLabInstance(List.of(new DefaultInstance()))),
                new WorkspaceProperties(false, null, false, null, WorkspaceProperties.CreationPolicy.SELF_SERVICE));

        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("endpoints", endpoints);
        var validator = new LocalValidatorFactoryBean();
        validator.setConstraintValidatorFactory(new SpringConstraintValidatorFactory(beans));
        validator.afterPropertiesSet();

        MockMvcBuilders.standaloneSetup(limited)
                .setControllerAdvice(new WorkspaceControllerAdvice(), new GlobalControllerAdvice())
                .setValidator(validator)
                .build()
                .perform(post("/workspaces/gitlab/" + request)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"accessToken":"glpat-not-real","groupFullPath":"my-group"}
                                """))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "90"))
                .andExpect(jsonPath("$.detail").value("GitLab limits requests at the moment. Try again in 2 minutes."));
    }

    private static final class DefaultInstance implements WorkspaceProviderAvailability {
        @Override
        public IntegrationKind kind() {
            return IntegrationKind.GITLAB;
        }

        @Override
        public Optional<String> hintUrl() {
            return Optional.of("https://gitlab.lrz.de");
        }
    }

    private static void assertForbidden(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }
}
