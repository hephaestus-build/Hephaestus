package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHRepositoryPermission;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

class GitHubAccessReaderTest extends BaseUnitTest {

    private static final long ADA = 11L;
    private static final long GRACE = 12L;
    private static final String REPOSITORY_MEDIA_TYPE = "application/vnd.github.v3.repository+json";

    /** GitHub's answer to one path; {@code accept} limits it to requests that send that media type. */
    private record Answer(
            HttpStatus status, String body, @Nullable String accept) {
        Answer(HttpStatus status, String body) {
            this(status, body, null);
        }
    }

    /** GitHub answers in process, by request path, so no request leaves the test. Ada and Grace exist. */
    private GitHubAccessReader reader(Map<String, Answer> answers) {
        var known = new HashMap<>(answers);
        known.putIfAbsent("/user/" + ADA, new Answer(HttpStatus.OK, "{\"id\":11,\"login\":\"ada\"}"));
        known.putIfAbsent("/user/" + GRACE, new Answer(HttpStatus.OK, "{\"id\":12,\"login\":\"grace\"}"));
        var properties = mock(GitHubSyncProperties.class);
        when(properties.graphqlTimeout()).thenReturn(Duration.ofSeconds(5));
        ExchangeFilterFunction github = (request, _) -> {
            assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer installation-token");
            Answer answer = known.get(request.url().getPath());
            if (answer == null
                    || (answer.accept() != null
                            && !answer.accept().equals(request.headers().getFirst(HttpHeaders.ACCEPT)))) {
                answer = new Answer(HttpStatus.NOT_FOUND, "{\"message\":\"Not Found\"}");
            }
            // A 204 carries no body and no content type, as GitHub sends it.
            return Mono.just(
                    answer.body().isEmpty()
                            ? ClientResponse.create(answer.status()).build()
                            : ClientResponse.create(answer.status())
                                    .header(HttpHeaders.CONTENT_TYPE, "application/json")
                                    .body(answer.body())
                                    .build());
        };
        return new GitHubAccessReader(GitHubCallsFixture.over(github, "installation-token"), properties);
    }

    @Test
    void shouldReportTheRoleOfAnActiveOrganizationMemberFoundByTheirId() {
        var reader = reader(Map.of(
                "/orgs/acme/memberships/ada", new Answer(HttpStatus.OK, "{\"state\":\"active\",\"role\":\"admin\"}")));

        assertThat(reader.organizationRole(7L, "acme", ADA)).contains("admin");
    }

    @Test
    void shouldReadThePersonUnderTheirCurrentLoginAfterARename() {
        var reader = reader(Map.of(
                "/user/" + ADA,
                new Answer(HttpStatus.OK, "{\"id\":11,\"login\":\"ada-renamed\"}"),
                "/orgs/acme/memberships/ada",
                new Answer(HttpStatus.OK, "{\"state\":\"active\",\"role\":\"member\"}")));

        assertThat(reader.organizationRole(7L, "acme", ADA)).isEmpty();
    }

    @Test
    void shouldReportNoMembershipForAnInvitationABillingManagerOrSomeoneOutside() {
        var reader = reader(Map.of(
                "/orgs/acme/memberships/ada",
                new Answer(HttpStatus.OK, "{\"state\":\"pending\",\"role\":\"member\"}"),
                "/orgs/acme/memberships/grace",
                new Answer(HttpStatus.OK, "{\"state\":\"active\",\"role\":\"billing_manager\"}")));

        assertThat(reader.organizationRole(7L, "acme", ADA)).isEmpty();
        assertThat(reader.organizationRole(7L, "acme", GRACE)).isEmpty();
        assertThat(reader.organizationRole(7L, "other", ADA)).isEmpty();
    }

    @Test
    void shouldConfirmBothTheCurrentOrganizationIdAndLogin() {
        var reader = reader(Map.of(
                "/orgs/acme", new Answer(HttpStatus.OK, "{\"id\":9,\"login\":\"Acme\"}"),
                "/orgs/old", new Answer(HttpStatus.OK, "{\"id\":9,\"login\":\"Acme\"}")));

        assertThat(reader.organizationMatches(7L, "acme", 9L)).isTrue();
        assertThat(reader.organizationMatches(7L, "acme", 10L)).isFalse();
        assertThat(reader.organizationMatches(7L, "old", 9L)).isFalse();
        assertThat(reader.organizationMatches(7L, "gone", 9L)).isFalse();
    }

    @Test
    void shouldConfirmBothTheCurrentTeamIdAndSlug() {
        var reader = reader(Map.of(
                "/orgs/acme/teams/core", new Answer(HttpStatus.OK, "{\"id\":42,\"slug\":\"core\"}"),
                "/orgs/acme/teams/old", new Answer(HttpStatus.OK, "{\"id\":42,\"slug\":\"core\"}")));

        assertThat(reader.teamMatches(7L, "acme", "core", 42L)).isTrue();
        assertThat(reader.teamMatches(7L, "acme", "core", 43L)).isFalse();
        assertThat(reader.teamMatches(7L, "acme", "old", 42L)).isFalse();
        assertThat(reader.teamMatches(7L, "acme", "gone", 42L)).isFalse();
    }

    @Test
    void shouldReportNoAccessForAnAccountThatNoLongerExists() {
        var reader = reader(Map.of("/user/" + ADA, new Answer(HttpStatus.NOT_FOUND, "{\"message\":\"Not Found\"}")));

        assertThat(reader.teamRole(7L, "acme", "core", ADA)).isEmpty();
    }

    @Test
    void shouldReportACollaboratorsBaseRoleOnlyWhenGitHubListsThemAsACollaborator() {
        var reader = reader(Map.of(
                "/repos/acme/widgets/collaborators/ada",
                new Answer(HttpStatus.NO_CONTENT, ""),
                "/repos/acme/widgets/collaborators/ada/permission",
                new Answer(
                        HttpStatus.OK,
                        "{\"role_name\":\"release-manager\",\"user\":{\"permissions\":"
                                + "{\"pull\":true,\"triage\":true,\"push\":true,\"maintain\":false}}}"),
                "/repos/acme/widgets/collaborators/grace/permission",
                new Answer(HttpStatus.OK, "{\"permission\":\"read\",\"role_name\":\"read\"}")));

        assertThat(reader.collaboratorRole(7L, "acme", "widgets", ADA)).contains("write");
        assertThat(reader.collaboratorRole(7L, "acme", "widgets", GRACE)).isEmpty();
    }

    @Test
    void shouldKeepRepositoryPermissionsConsistentAcrossGraphQlAndRest() {
        for (var permission : GHRepositoryPermission.values()) {
            var name = permission.name();
            assertThat(GitHubAccessReader.permissionName(permission)).isEqualTo(name);
            assertThat(GitHubAccessReader.permissionName(name.toLowerCase(Locale.ROOT)))
                    .isEqualTo(name);
            assertThat(GitHubAccessReader.READ_PERMISSIONS).contains(name);
        }
        GHRepositoryPermission absent = null;
        assertThat(GitHubAccessReader.READ_PERMISSIONS)
                .doesNotContain(GitHubAccessReader.permissionName(absent), GitHubAccessReader.permissionName("other"));
    }

    @Test
    void shouldReportTheTeamsRoleOnARepositoryItCanAccess() {
        var reader = reader(Map.of(
                "/orgs/acme/teams/core/repos/acme/widgets",
                new Answer(HttpStatus.OK, "{\"role_name\":\"triage\"}", REPOSITORY_MEDIA_TYPE),
                "/orgs/acme/teams/core/repos/acme/tools",
                new Answer(
                        HttpStatus.OK,
                        "{\"role_name\":\"deployer\",\"permissions\":{\"pull\":true,\"push\":true,\"admin\":false}}",
                        REPOSITORY_MEDIA_TYPE)));

        assertThat(reader.teamRepositoryRole(7L, "acme", "core", "acme", "widgets"))
                .contains("triage");
        assertThat(reader.teamRepositoryRole(7L, "acme", "core", "acme", "tools"))
                .contains("write");
        assertThat(reader.teamRepositoryRole(7L, "acme", "core", "acme", "gadgets"))
                .isEmpty();
    }

    @Test
    void shouldFailRatherThanReportNoAccessWhenTheTeamCheckComesBackWithoutTheRepository() {
        var reader = reader(Map.of("/orgs/acme/teams/core/repos/acme/widgets", new Answer(HttpStatus.NO_CONTENT, "")));

        assertThatThrownBy(() -> reader.teamRepositoryRole(7L, "acme", "core", "acme", "widgets"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldFailWhenGitHubCannotAnswerRatherThanReportNoAccess() {
        var reader = reader(Map.of(
                "/orgs/acme/teams/core/memberships/ada",
                new Answer(HttpStatus.BAD_GATEWAY, "{\"message\":\"Server Error\"}")));

        assertThatThrownBy(() -> reader.teamRole(7L, "acme", "core", ADA))
                .isInstanceOf(WebClientResponseException.class);
    }
}
