package de.tum.cit.aet.hephaestus.notifications.subscriptions;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class NotificationAccountErasureAdapter {
    private final NotificationSubscriptionRepository subscriptions;
    private final OwnerScope owners;

    @Transactional
    public void eraseAccount(long accountId) {
        owners.ofJob(accountId);
        subscriptions.deleteAllByAccountId(accountId);
    }
}
