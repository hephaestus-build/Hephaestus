package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipPageQuery;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** These export fixtures store data in PostgreSQL and have no workerd objects. */
@TestConfiguration(proxyBeanMethods = false)
public class EmptyMentorHistory {
    @Bean
    RuntimeClient exportRuntime(ObjectMapper mapper, MembershipPageQuery people) {
        var client = mock(RuntimeClient.class);
        when(client.post(
                        eq("control"),
                        anyLong(),
                        startsWith("mentor:"),
                        startsWith("account:"),
                        eq(1L),
                        eq("PERSONAL"),
                        eq("export"),
                        any()))
                .thenAnswer(call -> {
                    JsonNode body = call.getArgument(7);
                    long account = Long.parseLong(body.at("/owner/person").asString());
                    assertThat(body.at("/owner/kind").asString()).isEqualTo("mentor");
                    assertThat(body.required("op").asString()).isEqualTo("export");
                    assertThat(call.getArgument(2, String.class)).isEqualTo("mentor:" + account);
                    assertThat(call.getArgument(3, String.class)).isEqualTo("account:" + account);
                    assertThat(people.isCurrentMember(call.getArgument(1), account))
                            .isTrue();
                    return mapper.readTree("""
                    {"ok":true,"value":{"state":"finished","rows":[]}}
                    """);
                });
        return client;
    }
}
