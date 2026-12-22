package de.tum.cit.aet.hephaestus.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExportService;
import de.tum.cit.aet.hephaestus.accounts.auth.web.AccountExportController;
import de.tum.cit.aet.hephaestus.reviews.scan.RepositoryReviewController;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanExportService;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanReportQueryService;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanReportItemsService;
import de.tum.cit.aet.hephaestus.reviews.scan.RepositoryReviewRequestService;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.RepositoryReviewRequestDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.net.URI;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class PublicAsyncLocationTest extends BaseUnitTest {
    @BeforeEach
    void authenticateOnWorkspaceHost() {
        var jwt = Jwt.withTokenValue("test-token")
                .header("alg", "none")
                .subject("41")
                .claim("jti", "00000000-0000-0000-0000-000000000041")
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        var request = new MockHttpServletRequest();
        request.setScheme("https");
        request.setServerName("workspace.example.test");
        request.addHeader("X-Forwarded-Host", "other.example.test");
        request.addHeader("X-Forwarded-Prefix", "/api");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void clearRequest() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void shouldPublishTheExportStatusOnTheConfiguredApiOrigin() {
        var service = mock(AccountExportService.class);
        var export = new AccountExport();
        export.setId(13L);
        export.setAccountId(41L);
        when(service.requestExport(argThat(act -> act.account() == 41L))).thenReturn(export);
        var controller = new AccountExportController(service, urls());

        var response = controller.requestExport();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(response.getHeaders().getLocation())
                .isEqualTo(URI.create("https://public.example.test/api/user/exports/13"));
        assertThat(response.getBody())
                .isNotNull()
                .satisfies(body -> assertThat(body.id()).isEqualTo(13L));
    }

    @Test
    void shouldPublishTheRepositoryReviewOnTheConfiguredApiOrigin() {
        var requests = mock(RepositoryReviewRequestService.class);
        var request = mock(RepositoryReviewRequestDTO.class);
        var accepted = mock(ReviewDTO.class);
        UUID review = UUID.fromString("11111111-1111-4111-8111-111111111111");
        UUID key = UUID.fromString("22222222-2222-4222-8222-222222222222");
        var workspace = new WorkspaceContext(7L, "workspace", "Workspace", null, null, Set.of());
        when(accepted.id()).thenReturn(review);
        when(requests.start(7L, 41L, key, request)).thenReturn(accepted);
        var controller = new RepositoryReviewController(
                mock(ScanReportQueryService.class),
                urls(),
                mock(ScanExportService.class),
                requests,
                mock(ScanReportItemsService.class));

        var response = controller.reviewRepository(workspace, key, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(response.getHeaders().getLocation())
                .isEqualTo(URI.create("https://public.example.test/api/workspaces/workspace/practices/reviews/" + review));
        assertThat(response.getBody()).isSameAs(accepted);
    }

    private static PublicApiUrls urls() {
        return new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://public.example.test")));
    }
}
