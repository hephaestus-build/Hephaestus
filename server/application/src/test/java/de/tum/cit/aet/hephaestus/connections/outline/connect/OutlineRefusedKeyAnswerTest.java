package de.tum.cit.aet.hephaestus.connections.outline.connect;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.connections.outline.client.OutlineApiException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.ApplicationAdvices;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

class OutlineRefusedKeyAnswerTest extends BaseUnitTest {

    private static final class CurrentWorkspace implements HandlerMethodArgumentResolver {
        @Override
        public boolean supportsParameter(MethodParameter parameter) {
            return parameter.getParameterType() == WorkspaceContext.class;
        }

        @Override
        public Object resolveArgument(
                MethodParameter parameter,
                @Nullable ModelAndViewContainer container,
                NativeWebRequest request,
                @Nullable WebDataBinderFactory binders) {
            return new WorkspaceContext(1L, "team", "Team", null, null, Set.of());
        }
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldAskForAnotherKeyWhenOutlineRefusesTheNewOne() throws Exception {
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("token")
                        .header("alg", "none")
                        .subject("7")
                        .build()));
        var service = mock(OutlineConnectionAdminService.class);
        when(service.replaceToken(anyLong(), any(), anyLong()))
                .thenThrow(new InvalidInputException(
                        "Outline does not accept this key.",
                        new OutlineApiException("Outline /api/auth.info failed (HTTP 401)")));

        ApplicationAdvices.mvc(new CurrentWorkspace(), new OutlineConnectionAdminController(service))
                .perform(put("/connections/outline/token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"refused\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Outline does not accept this key."));
    }
}
