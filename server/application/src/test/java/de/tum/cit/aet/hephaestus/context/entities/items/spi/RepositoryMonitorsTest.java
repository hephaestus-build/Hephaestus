package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

/** Two tools answer as one, and what neither tool has fails. */
class RepositoryMonitorsTest extends BaseUnitTest {
    private static final RepositoryMonitor MONITOR =
            new RepositoryMonitor(5L, 1L, 2L, 3L, "acme/app", List.of(), null, null, null, false, false);

    @Mock
    private ToolRepositories first;

    @Mock
    private ToolRepositories second;

    private RepositoryMonitors monitors;

    @BeforeEach
    void setUp() {
        monitors = new RepositoryMonitors(List.of(first, second));
    }

    @Test
    void shouldLetTheToolOfTheConnectionAddTheMonitor() {
        when(first.add(1L, 2L, "acme/app", 3L)).thenReturn(Optional.empty());
        when(second.add(1L, 2L, "acme/app", 3L)).thenReturn(Optional.of(MONITOR));

        assertThat(monitors.add(1L, 2L, "acme/app", 3L)).isEqualTo(MONITOR);
        assertThatThrownBy(() -> monitors.add(1L, 9L, "acme/app", 3L)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldFailWhenNoToolHasTheMonitorToRename() {
        when(second.rename(1L, 5L, "acme/moved")).thenReturn(true);

        monitors.rename(1L, 5L, "acme/moved");
        assertThatThrownBy(() -> monitors.rename(8L, 5L, "acme/moved")).isInstanceOf(EntityNotFoundException.class);
    }

    /** Removals lock the repositories in this order. */
    @Test
    void shouldJoinTheRepositoriesOfBothToolsInIdOrder() {
        when(first.removalRepositoryIds(1L, null)).thenReturn(List.of(30L, 10L));
        when(second.removalRepositoryIds(1L, null)).thenReturn(List.of(20L));

        assertThat(monitors.removalRepositoryIds(1L, null)).containsExactly(10L, 20L, 30L);
    }
}
