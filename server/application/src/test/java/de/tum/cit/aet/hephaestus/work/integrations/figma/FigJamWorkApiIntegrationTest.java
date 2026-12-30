package de.tum.cit.aet.hephaestus.work.integrations.figma;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.work.conformance.ToolWorkContract;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;

class FigJamWorkApiIntegrationTest extends ToolWorkContract {
    @Autowired
    private BoardStorageData boards;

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
        return Set.of(TYPES, "/work/figma/boards", "/work/figma/insights");
    }

    @Override
    protected Work prepare() {
        var sender = persistUser("testuser");
        var other = persistUser("mentor");
        var workspace = createWorkspace("figma-contract", "Contract", "figma-contract", AccountType.ORG, sender);
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        long board = BoardRows.board(workspace.getId());
        long item = boards.item(workspace, board);
        boards.version(workspace, board, accountId(sender));
        return new Work(
                "figma-contract", accountId(sender), accountId(other), Map.of("figma.board", Long.toString(item)));
    }
}
