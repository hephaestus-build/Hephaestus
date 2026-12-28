package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class WorkResultAccessTest extends BaseUnitTest {
    private final ProductItemQuery items = mock(ProductItemQuery.class);
    private final AccountIdentityQuery identities = mock(AccountIdentityQuery.class);
    private final StandingWorkspaceAccess access = mock(StandingWorkspaceAccess.class);
    private final WorkResultAccess grants = new WorkResultAccess(items, identities, access, mock(WorkItems.class));
    private final ItemRef item = new ItemRef(1, 3, new ItemKind("scm.pull_request"), 3L, null, null);

    @Test
    void admitsBothAuthorsButNeitherTheReviewerNorAnotherMember() {
        for (long account = 7; account <= 10; account++) {
            when(access.isMember(1, account)).thenReturn(true);
        }
        for (long account = 7; account <= 8; account++) {
            when(identities.resolveActiveAccountId(1L, Long.toString(account), null))
                    .thenReturn(Optional.of(account));
        }
        when(items.find(1, 3)).thenReturn(Optional.of(item));
        when(items.pin(item, null))
                .thenReturn(ItemFixtures.snapshot(item, Map.of())
                        .roles(List.of(
                                holder("7", AboutRole.AUTHOR),
                                holder("8", AboutRole.AUTHOR),
                                holder("9", AboutRole.REVIEWER)))
                        .build());
        assertThat(grants.isAuthor(1, 3, 7)).isTrue();
        assertThat(grants.isAuthor(1, 3, 8)).isTrue();
        assertThat(grants.isAuthor(1, 3, 9)).isFalse();
        assertThat(grants.isAuthor(1, 3, 10)).isFalse();
        when(access.isMember(1, 7)).thenReturn(false);
        assertThat(grants.isAuthor(1, 3, 7)).isFalse();
    }

    @Test
    void aReplyDoesNotGiveTheCommenterAccessToTheWholeThread() {
        when(access.isMember(1, 7)).thenReturn(true);
        var thread = new ItemRef(1, 3, new ItemKind("chat.thread"), 3L, null, null);
        when(items.find(1, 3)).thenReturn(Optional.of(thread));
        assertThat(grants.isAuthor(1, 3, 7)).isFalse();
        verifyNoInteractions(identities);
    }

    @Test
    void doesNotUseAnOldAuthorWhenTheSourceIsNoLongerReadable() {
        when(access.isMember(1, 7)).thenReturn(true);
        when(items.find(1, 3)).thenReturn(Optional.of(item));
        when(items.pin(item, null)).thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Removed"));
        assertThat(grants.isAuthor(1, 3, 7)).isFalse();
        verifyNoInteractions(identities);
    }

    private static RoleHolder holder(String subject, AboutRole role) {
        return new RoleHolder(role, new PersonIdentity(1, subject, null), true, false);
    }
}
