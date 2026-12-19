package de.tum.cit.aet.hephaestus.integration.core.framework;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemLister;
import java.util.List;

/** Scan scopes for a test that builds its service by hand. */
public final class ScanScopesFixtures {
    private ScanScopesFixtures() {}

    /** The scan scope of the code-host adapters: their listers enumerate a repository. */
    public static ScanScopes repositories() {
        var lister = mock(ItemLister.class);
        when(lister.containerKind()).thenReturn(new ItemKind("scm.repository"));
        return new ScanScopes(List.of(lister));
    }
}
