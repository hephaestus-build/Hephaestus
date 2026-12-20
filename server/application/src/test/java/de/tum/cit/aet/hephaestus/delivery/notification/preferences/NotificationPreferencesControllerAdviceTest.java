package de.tum.cit.aet.hephaestus.delivery.notification.preferences;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.testconfig.ApplicationAdvices;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class NotificationPreferencesControllerAdviceTest extends BaseUnitTest {

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static Stream<RuntimeException> lostRaces() {
        return Stream.of(
                new DataIntegrityViolationException("duplicate key"),
                new ObjectOptimisticLockingFailureException(NotificationSubscription.class, 1L));
    }

    @ParameterizedTest
    @MethodSource("lostRaces")
    void shouldAskForAReloadWhenAnotherWriteSavedThePreferencesFirst(RuntimeException lost) throws Exception {
        var subscriptions = mock(NotificationSubscriptionService.class);
        when(subscriptions.update(anyLong(), any(), any(), anyBoolean())).thenThrow(lost);
        var person = new JwtAuthenticationToken(
                Jwt.withTokenValue("token").header("alg", "none").subject("7").build());
        SecurityContextHolder.getContext().setAuthentication(person);

        ApplicationAdvices.mvc(null, new NotificationPreferencesController(subscriptions))
                .perform(put("/user/notification-preferences")
                        .principal(person)
                        .header("If-Match", "\"1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productFeedback\":false,\"workspaceAlerts\":true}"))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.detail")
                        .value("The notification preferences changed. Reload them before you save."));
    }
}
