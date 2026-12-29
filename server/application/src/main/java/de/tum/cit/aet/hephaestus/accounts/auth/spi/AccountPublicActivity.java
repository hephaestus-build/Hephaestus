package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import java.util.Collection;
import java.util.Set;

public interface AccountPublicActivity {
    boolean visible(long accountId);

    /** Those of the accounts whose person shows their activity. */
    Set<Long> visibleAmong(Collection<Long> accountIds);

    boolean setVisible(long accountId, boolean visible);
}
