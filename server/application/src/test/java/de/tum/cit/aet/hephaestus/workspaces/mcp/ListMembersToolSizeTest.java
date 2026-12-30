package de.tum.cit.aet.hephaestus.workspaces.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.accounts.auth.dto.ProviderIdentityRefDTO;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpResultSize;
import de.tum.cit.aet.hephaestus.workspaces.Membership.RoleSource;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.dto.PublicActivityAnswer;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceMembershipDTO;
import java.time.Instant;
import java.util.Collections;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** A full page of members fits the size budget of {@link McpResultSize}, with a login on every provider. */
@Tag("unit")
class ListMembersToolSizeTest {

    @Test
    void shouldFitAPageOfMembersInTheBudgetWhenEachHasALoginOnEveryProvider() {
        String name = "A name of forty characters, which is long";
        String avatar = "https://avatars.githubusercontent.com/u/9000000000?v=4";
        var identities = Stream.of("GITHUB", "GITLAB", "SLACK")
                .map(provider -> new ProviderIdentityRefDTO(ProviderReference.Origin.connection(
                                123L, IntegrationKind.fromName(provider), "https://example.test")
                        .person("1234", "a-login-of-thirty-nine-characters-long", name, avatar)))
                .toList();
        var member = new WorkspaceMembershipDTO(
                new AccountRefDTO("9000000000", Account.Status.ACTIVE, name, avatar, identities),
                WorkspaceRole.MEMBER,
                RoleSource.PROVIDER,
                Instant.parse("2026-11-30T12:00:00.123456Z"),
                null,
                false,
                true,
                true,
                PublicActivityAnswer.NOT_ANSWERED);

        assertThat(McpResultSize.bytes(
                        new ListMembersTool.Result(Collections.nCopies(ListMembersTool.PAGE_SIZE, member), 0, true)))
                .isLessThan(McpResultSize.BUDGET_BYTES);
    }
}
