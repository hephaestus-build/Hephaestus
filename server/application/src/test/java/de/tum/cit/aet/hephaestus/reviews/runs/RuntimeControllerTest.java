package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.budgets.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionWaits;
import de.tum.cit.aet.hephaestus.organizations.workspaces.RuntimeDirectory;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.node.JsonNodeFactory;

@Tag("unit")
class RuntimeControllerTest {
    private final ReviewOperations operations = mock(ReviewOperations.class);
    private final SessionCallbacks personal = mock(SessionCallbacks.class);
    private final RuntimeDirectory directory = mock();
    private final OrganizationJobs jobs = mock();
    private final OrganizationContext customer = new OrganizationContext(12, "second.example", false);
    private final SessionWaits waits = mock();
    private final RuntimeController controller = new RuntimeController(
            operations,
            new SessionOperations(
                    List.of(personal), mock(RuntimePayments.class), mock(ReviewRequestTransactions.class), waits),
            new RuntimeOrganizations(directory, jobs));
    private final UUID run = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @BeforeEach
    void directory() {
        when(directory.organizationOf(7L)).thenReturn(Optional.of(12L));
        when(jobs.active(12L)).thenReturn(Optional.of(customer));
    }

    @Test
    void shouldRefuseAWorkspaceWithoutAnActiveOrganization() throws IOException {
        when(jobs.active(12L)).thenReturn(Optional.empty());
        assertThat(controller
                        .invoke("record", request("7", run.toString(), "1"))
                        .path("reason")
                        .asString(""))
                .isEqualTo("denied");
        verifyNoInteractions(operations);
    }

    private MockHttpServletRequest request(String workspace, String owner, String generation) {
        var request = new MockHttpServletRequest();
        request.addHeader("X-Runtime-Workspace", workspace);
        request.addHeader("X-Runtime-Owner", "run:" + owner);
        request.addHeader("X-Runtime-Principal", "system");
        request.addHeader("X-Runtime-Audience", "PERSONAL");
        request.addHeader("X-Runtime-Generation", generation);
        var body = """
            {"op":"record","key":"1","workspace":"%s","body":{"run":"%s"}}
            """.formatted(workspace, run);
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    @Test
    void shouldOnlyAcceptBoundedPausesOnARateRefusalWithoutUsage() {
        var body = JsonNodeFactory.instance
                .objectNode()
                .put("lease", "one")
                .put("end", "failed")
                .put("reason", "PROVIDER_FAILED")
                .put("cooldownMs", 5000);
        RuntimeProtocol.settlement(body);
        for (long invalid : new long[] {-1, 0, 2147483648L}) {
            body.put("cooldownMs", invalid);
            assertThatThrownBy(() -> RuntimeProtocol.settlement(body)).hasMessage("invalid");
        }
        body.put("cooldownMs", 5000).put("end", "uncertain");
        assertThatThrownBy(() -> RuntimeProtocol.settlement(body)).hasMessage("invalid");
        body.put("end", "failed").putObject("usage");
        assertThatThrownBy(() -> RuntimeProtocol.settlement(body)).hasMessage("invalid");
    }

    @Test
    void shouldRejectAliasesAndMixedHeadersBeforeDispatch() throws IOException {
        var duplicate = request("7", run.toString(), "1");
        duplicate.addHeader("X-Runtime-Audience", "BOARD");
        for (var request : new MockHttpServletRequest[] {
            duplicate,
            request("07", run.toString(), "1"),
            request("7", "0-0-0-0-1", "1"),
            request("7", run.toString(), "+1"),
            request("7", UUID.randomUUID().toString(), "1")
        }) {
            var refusal = controller.invoke("record", request);
            assertThat(refusal.path("reason").asString("")).isEqualTo("denied");
        }
        verifyNoInteractions(operations);
    }

    @Test
    void shouldPassTheExactBindingToTheOperation() throws IOException {
        var binding = new RuntimeBinding(7, run, "system", 1, "PERSONAL");
        when(operations.invoke(eq(binding), eq("record"), any())).thenAnswer(invocation -> {
            assertThat(OrganizationContext.current()).contains(customer);
            assertThat(OrganizationJobs.currentWorkspace()).contains(7L);
            return RuntimeProtocol.object().put("position", 1);
        });
        var accepted = controller.invoke("record", request("7", run.toString(), "1"));
        assertThat(accepted.at("/value/position").intValue()).isEqualTo(1);
        assertThat(OrganizationContext.current()).isEmpty();
    }

    private MockHttpServletRequest session(String owner, String audience, String principal) {
        var request = new MockHttpServletRequest();
        request.addHeader("X-Runtime-Workspace", "7");
        request.addHeader("X-Runtime-Owner", "session:" + owner);
        request.addHeader("X-Runtime-Principal", principal);
        request.addHeader("X-Runtime-Audience", audience);
        request.addHeader("X-Runtime-Generation", "1");
        request.setContent("""
            {"op":"profile","key":"1","workspace":"7","body":{"owner":{"kind":"session","address":"personal:7/4"}}}
            """.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    @Test
    void shouldServeAMentorOnlyInItsOwnWorkspaceAndForItsOwnPerson() throws IOException {
        when(personal.kind()).thenReturn("personal");
        for (var request : List.of(
                session("personal:7/4", "PERSONAL", "account:3"),
                session("personal:7/4", "PERSONAL", "system"),
                session("personal:7/4", "PERSONAL", "account:04"),
                session("personal:7/4", "OPERATIONAL", "account:4"),
                session("personal:7/4", "BOARD", "account:4"),
                session("personal:8/4", "PERSONAL", "account:4"),
                session("personal:7/3", "PERSONAL", "account:3"),
                session("shared:4", "PERSONAL", "account:4"))) {
            assertThat(controller.invoke("profile", request).path("reason").asString(""))
                    .isEqualTo("denied");
        }
        verify(personal, never()).invoke(any(), any(), any());
        verifyNoInteractions(operations);

        var binding = new Binding(7, "session:personal:7/4", 4, 1, "PERSONAL");
        when(personal.invoke(eq(binding), eq("profile"), any())).thenAnswer(call -> {
            assertThat(OrganizationJobs.currentWorkspace()).contains(7L);
            return RuntimeProtocol.object();
        });
        assertThat(controller
                        .invoke("profile", session("personal:7/4", "PERSONAL", "account:4"))
                        .path("ok")
                        .asBoolean())
                .isTrue();
    }

    @Test
    void shouldRegisterAWaitBeforeCheckingForAConcurrentModelChange() throws IOException {
        when(personal.kind()).thenReturn("personal");
        var binding = new Binding(7, "session:personal:7/4", 4, 1, "PERSONAL");
        when(personal.invoke(eq(binding), eq("model"), any()))
                .thenThrow(new IllegalArgumentException("unbound"))
                .thenReturn(RuntimeProtocol.object().put("id", "bound"));
        var request = session("personal:7/4", "PERSONAL", "account:4");
        request.setContent("""
            {"op":"model","key":"1","workspace":"7","body":{"owner":{"kind":"session","address":"personal:7/4"}}}
            """.getBytes(StandardCharsets.UTF_8));
        assertThat(controller.invoke("model", request).at("/value/id").asString())
                .isEqualTo("bound");
        var registered = ArgumentCaptor.forClass(UUID.class);
        verify(waits).register(eq(7L), eq("personal:7/4"), registered.capture(), eq(false));
        verify(waits).clear(7, "personal:7/4", registered.getValue());
    }

    @Test
    void shouldGiveARepeatedModelCallTheSamePurchaseAndEachSessionItsOwn() {
        var body = RuntimeProtocol.object()
                .put("call", "a".repeat(64))
                .put("attempt", 1)
                .put("inputDigest", "b".repeat(64));
        var first = new Binding(7, "session:personal:7/4", 4, 1, "PERSONAL");
        var purchase = SessionOperations.attempt(first, body);
        assertThat(SessionOperations.attempt(first, body)).isEqualTo(purchase);
        assertThat(SessionOperations.attempt(new Binding(7, "session:personal:7/5", 5, 1, "PERSONAL"), body)
                        .run())
                .isNotEqualTo(purchase.run());
        assertThat(SessionOperations.attempt(first, body.deepCopy().put("attempt", 2)))
                .isNotEqualTo(purchase);
        assertThat(purchase.sessionAccount())
                .as("the ledger names the person, so their erasure finds it")
                .isEqualTo(4L);
        assertThat(SessionOperations.attempt(new Binding(7, "session:shared:5", 0, 1, "OPERATIONAL"), body)
                        .sessionAccount())
                .as("a shared session has no person")
                .isNull();
    }

    @Test
    void shouldKeepTheFirstCauseOfACallAndNeverThePersonWhoAsked() {
        var asked = RuntimeProtocol.object();
        var cause =
                asked.putObject("cause").put("source", "person").put("id", "4").put("at", "2026-12-30T10:00:00Z");
        assertThatThrownBy(() -> SessionOperations.cause(asked)).hasMessage("invalid");
        cause.put("root", "request");
        assertThat(SessionOperations.cause(asked))
                .isEqualTo(RuntimeProtocol.object().put("source", "person").put("root", "request"));

        var event = RuntimeProtocol.object();
        event.putObject("cause").put("source", "event").put("id", "wake").put("at", "2026-12-30T10:00:00Z");
        assertThat(SessionOperations.cause(event))
                .isEqualTo(RuntimeProtocol.object().put("source", "event").put("root", "wake"));
    }
}
