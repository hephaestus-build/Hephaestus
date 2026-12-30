package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRuntime;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipPageQuery;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** These export fixtures store data in PostgreSQL and have no workerd objects. */
public interface EmptyMentorHistory {
    @TestComponent
    @Primary
    class HistoryRuntime extends MentorRuntime {
        private volatile @Nullable RuntimeClient fixture;

        public HistoryRuntime(ObjectProvider<RuntimeClient> clients) {
            super(clients);
        }

        @Override
        public RuntimeClient requireClient() {
            var client = fixture;
            return client == null ? super.requireClient() : client;
        }
    }

    @AfterEach
    default void clearMentorHistoryFixture(@Autowired HistoryRuntime runtime) {
        runtime.fixture = null;
    }

    @BeforeEach
    default void emptyMentorHistory(
            @Autowired HistoryRuntime runtime,
            @Autowired ObjectProvider<RuntimeClient> clients,
            @Autowired ObjectMapper mapper,
            @Autowired MembershipPageQuery people) {
        if (clients.getIfAvailable() != null) return;
        var client = mock(RuntimeClient.class);
        when(client.post(
                        eq("control"),
                        anyLong(),
                        startsWith("session:mentor:"),
                        startsWith("account:"),
                        eq(1L),
                        eq("PERSONAL"),
                        eq("export"),
                        any()))
                .thenAnswer(call -> {
                    JsonNode body = call.getArgument(7);
                    long workspace = call.getArgument(1);
                    long account =
                            Long.parseLong(call.getArgument(3, String.class).substring("account:".length()));
                    String address = "mentor:" + workspace + "/" + account;
                    assertThat(body.at("/owner/kind").asString()).isEqualTo("session");
                    assertThat(body.at("/owner/address").asString()).isEqualTo(address);
                    assertThat(body.required("op").asString()).isEqualTo("export");
                    assertThat(call.getArgument(2, String.class)).isEqualTo("session:" + address);
                    assertThat(people.isCurrentMember(workspace, account)).isTrue();
                    return mapper.readTree("""
                    {"ok":true,"value":{"state":"finished","rows":[]}}
                    """);
                });
        runtime.fixture = client;
    }
}
