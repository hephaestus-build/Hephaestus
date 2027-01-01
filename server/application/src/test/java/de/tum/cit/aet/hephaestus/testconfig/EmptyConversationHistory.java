package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;

import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** These export fixtures store data in PostgreSQL and have no workerd objects: each personal session exports no row. */
public interface EmptyConversationHistory {
    @BeforeEach
    default void emptyConversationHistory(@Autowired RuntimeClient runtime, @Autowired ObjectMapper mapper) {
        doAnswer(call -> {
                    JsonNode body = call.getArgument(5);
                    long workspace = call.getArgument(1);
                    long account =
                            Long.parseLong(call.getArgument(3, String.class).substring("account:".length()));
                    String address = "personal:" + workspace + "/" + account;
                    assertThat(body.at("/owner/kind").asString()).isEqualTo("session");
                    assertThat(body.at("/owner/address").asString()).isEqualTo(address);
                    assertThat(body.required("op").asString()).isEqualTo("export");
                    assertThat(call.getArgument(2, String.class)).isEqualTo("session:" + address);
                    return mapper.readTree("""
                    {"ok":true,"value":{"state":"finished","rows":[]}}
                    """);
                })
                .when(runtime)
                .post(
                        eq("control"),
                        anyLong(),
                        startsWith("session:personal:"),
                        startsWith("account:"),
                        eq("export"),
                        any());
    }
}
