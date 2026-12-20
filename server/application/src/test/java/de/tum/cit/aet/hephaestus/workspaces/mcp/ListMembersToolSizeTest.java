package de.tum.cit.aet.hephaestus.workspaces.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.mcp.McpResultSize;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** A full page of members fits the size budget of {@link McpResultSize}, with a login on every provider. */
@Tag("unit")
class ListMembersToolSizeTest {

    @Test
    void shouldFitAPageOfMembersInTheBudgetWhenEachHasALoginOnEveryProvider() {
        var logins = List.of(
                new ListMembersTool.Login("GITHUB", "a-login-of-thirty-nine-characters-long"),
                new ListMembersTool.Login("GITLAB", "a-login-of-thirty-nine-characters-long"),
                new ListMembersTool.Login("SLACK", "a-login-of-thirty-nine-characters-long"));
        var members = IntStream.range(0, ListMembersTool.PAGE_SIZE)
                .mapToObj(index ->
                        new ListMembersTool.Member(String.valueOf(9_000_000_000L + index), "MEMBER", true, logins))
                .toList();

        assertThat(McpResultSize.bytes(new ListMembersTool.Result(members, 0, true)))
                .isLessThan(McpResultSize.BUDGET_BYTES);
    }
}
