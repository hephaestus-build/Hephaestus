package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.ai.budgets.runtime.ModelPermission;
import de.tum.cit.aet.hephaestus.ai.budgets.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionWaits;
import de.tum.cit.aet.hephaestus.organizations.workspaces.RuntimeDirectory;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.Logger;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.mvc.method.annotation.RequestResponseBodyMethodProcessor;
import tools.jackson.databind.json.JsonMapper;

/** The key of a provider is in the response that permits a call, and in no refusal and no log. */
@Tag("unit")
class RuntimeDispatchTest {
    private static final String KEY = "planted-provider-key-7f31";
    private static final String ADDRESS = "https://models.example/v1";

    private final SessionCallbacks personal = mock(SessionCallbacks.class);
    private final RuntimePayments payments = mock(RuntimePayments.class);
    private final RuntimeDirectory directory = mock();
    private final OrganizationJobs jobs = mock();
    private final MockMvc http = MockMvcBuilders.standaloneSetup(new RuntimeController(
                    mock(ReviewOperations.class),
                    new SessionOperations(
                            List.of(personal),
                            payments,
                            mock(ReviewRequestTransactions.class),
                            mock(SessionWaits.class)),
                    new RuntimeOrganizations(directory, jobs)))
            .build();

    @BeforeEach
    void session() {
        when(directory.organizationOf(7L)).thenReturn(Optional.of(12L));
        when(jobs.active(12L)).thenReturn(Optional.of(new OrganizationContext(12, "second.example", false)));
        when(personal.kind()).thenReturn("personal");
        var route = new ModelRoute(7, 1, UsageFundingSource.INSTANCE, DataHandlingTier.CLOUD, ModelTarget.NONE);
        when(personal.pay(any(), eq("dispatch"), any()))
                .thenAnswer(call ->
                        call.<Function<ModelRoute, Object>>getArgument(2).apply(route));
        when(payments.permittedAddress(any())).thenReturn(ADDRESS);
    }

    private String dispatch() throws Exception {
        return http.perform(MockMvcRequestBuilders.post("/internal/runtime/dispatch")
                        .header("X-Runtime-Workspace", "7")
                        .header("X-Runtime-Owner", "session:personal:7/4")
                        .header("X-Runtime-Principal", "account:4")
                        .header("X-Runtime-Audience", "PERSONAL")
                        .header("X-Runtime-Generation", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"op":"dispatch","key":"1","workspace":"7","body":{
                                 "owner":{"kind":"session","address":"personal:7/4"},
                                 "call":"%s","attempt":1,"inputDigest":"%s","lease":"lease"}}
                                """.formatted("a".repeat(64), "b".repeat(64))))
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    @Test
    void shouldCarryTheKeyInTheResponseAndInNoLog() throws Exception {
        var permission = new ModelPermission(
                "send", ADDRESS + "/chat/completions", "judge", new ModelPermission.Key("authorization", KEY));
        when(payments.dispatch(any(), any(), eq("lease"), eq(ADDRESS))).thenReturn(permission);
        try (var everything = new LogCapture(Logger.ROOT_LOGGER_NAME);
                var written = new LogCapture(RequestResponseBodyMethodProcessor.class, Level.TRACE)) {
            assertThat(JsonMapper.shared().readTree(dispatch()))
                    .isEqualTo(JsonMapper.shared().readTree("""
                    {"ok":true,"value":{"state":"send","url":"https://models.example/v1/chat/completions",
                     "model":"judge","key":{"header":"authorization","value":"%s"}}}""".formatted(KEY)));
            assertThat(written.messagesAtLeast(Level.TRACE))
                    .as("Spring logs the answer that it writes")
                    .anyMatch(message -> message.contains("Key[header=authorization, value=***]"));
            assertThat(everything.encoded()).noneMatch(line -> line.contains(KEY));
        }
        assertThat(permission.toString()).doesNotContain(KEY);
    }

    @ParameterizedTest
    @CsvSource({"unbound,unbound", "stale,stale", "the provider refused " + KEY + ",invalid"})
    void shouldNameOnlyTheReasonOfARefusal(String message, String reason) throws Exception {
        when(payments.dispatch(any(), any(), any(), any())).thenThrow(new IllegalArgumentException(message));
        try (var everything = new LogCapture(Logger.ROOT_LOGGER_NAME)) {
            assertThat(dispatch()).isEqualTo("{\"ok\":false,\"reason\":\"%s\"}".formatted(reason));
            assertThat(everything.encoded()).isNotEmpty().noneMatch(line -> line.contains(KEY));
        }
    }
}
