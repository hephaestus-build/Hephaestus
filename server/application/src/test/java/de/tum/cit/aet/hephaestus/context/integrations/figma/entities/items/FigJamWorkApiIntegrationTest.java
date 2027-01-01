package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.ToolWorkContract;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class FigJamWorkApiIntegrationTest extends ToolWorkContract {
    @Autowired
    private BoardStorageData boards;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Override
    protected IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    protected List<Type> types() {
        return List.of(new Type("figma.board", "/work/figma/boards", false));
    }

    @Override
    protected @Nullable Noun noun() {
        return null;
    }

    @Override
    protected Set<String> missing() {
        return Set.of();
    }

    @Override
    protected Work prepare() {
        var sender = persistUser("testuser");
        var other = persistUser("mentor");
        var workspace = createWorkspace("figma-contract", "Contract", "figma-contract", AccountType.ORG, sender);
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        // A member can send a board only while the workspace takes board reviews and they allow AI for their work.
        boards.takesBoardReviews(workspace, true);
        jdbc.update("UPDATE workspace SET practices_enabled = true WHERE id = ?", workspace.getId());
        jdbc.update(
                "UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id IN (?, ?)",
                accountId(sender),
                accountId(other));
        long board = BoardRows.board(workspace.getId());
        long item = boards.item(workspace, board);
        boards.version(workspace, board, accountId(sender));
        return new Work(
                "figma-contract", accountId(sender), accountId(other), Map.of("figma.board", Long.toString(item)));
    }
}
