package de.tum.cit.aet.hephaestus.integration.core.framework;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemLister;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ScanScopesTest {
    @Test
    void shouldHoldTheContainerKindOfEveryListerOnce() {
        var scopes =
                new ScanScopes(List.of(lister("scm.repository"), lister("scm.repository"), lister("docs.collection")));

        assertThat(scopes.values()).containsExactly("docs.collection", "scm.repository");
        assertThat(scopes.contains(new ItemKind("scm.repository"))).isTrue();
        assertThat(scopes.contains("docs.collection")).isTrue();
    }

    @Test
    void shouldNotHoldAMemberKind() {
        var scopes = new ScanScopes(List.of(lister("scm.repository")));

        assertThat(scopes.contains(new ItemKind("scm.file"))).isFalse();
        assertThat(scopes.contains("scm.pull_request")).isFalse();
    }

    @Test
    void shouldHoldNothingWithoutAnAdapter() {
        var scopes = new ScanScopes(List.of());

        assertThat(scopes.values()).isEmpty();
        assertThat(scopes.contains("scm.repository")).isFalse();
    }

    private static ItemLister lister(String containerKind) {
        var lister = mock(ItemLister.class);
        when(lister.containerKind()).thenReturn(new ItemKind(containerKind));
        return lister;
    }
}
