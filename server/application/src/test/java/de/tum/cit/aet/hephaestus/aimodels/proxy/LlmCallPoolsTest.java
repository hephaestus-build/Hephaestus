package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelPools;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPermitRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPool;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

/** Runs read the call pools through {@link RunModelPools} and get the answers that AI Models' own callers get. */
class LlmCallPoolsTest extends BaseUnitTest {
    private static final ModelTarget MODEL = new ModelTarget(UsageFundingSource.WORKSPACE, 3L, 11L, 7L);

    @Mock
    private LlmCallPoolRepository pools;

    @Mock
    private LlmCallPermitRepository permits;

    @Mock
    private LlmModelResolver models;

    private RunModelPools runPools;

    @BeforeEach
    void setUp() {
        runPools = new LlmCallPools(
                pools, permits, models, LlmCallPermitsTestFixtures.PROPERTIES, LlmCallPermitsTestFixtures.PERMIT_AGING);
    }

    @Test
    void shouldFindThePoolOfTheTargetsModel() {
        when(models.resolveCallPool(new LlmModelResolver.ConnectionRef(UsageFundingSource.WORKSPACE, 3L, 11L, 7L)))
                .thenReturn(42L);

        assertThat(runPools.poolFor(MODEL)).isEqualTo(42L);
    }

    @Test
    void shouldRefuseAModelThatIsGone() {
        when(models.resolveCallPool(new LlmModelResolver.ConnectionRef(UsageFundingSource.WORKSPACE, 3L, 11L, 7L)))
                .thenReturn(null);

        assertThatThrownBy(() -> runPools.poolFor(MODEL))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The configured model is no longer available");
    }

    @Test
    void shouldRefuseToLockAPoolThatIsGone() {
        when(pools.lockAdmission(42L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> runPools.lockAdmission(42L)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldCountTheLearnedLimitCappedByTheMaximumLessTheInteractiveReserve() {
        assertThat(runPools.measurementRoom(8, null)).isEqualTo(6);
        var pool = new LlmCallPool();
        pool.setLearnedLimit(12);
        pool.setMaxConcurrentCalls(8);
        when(pools.findById(42L)).thenReturn(Optional.of(pool));
        assertThat(runPools.measurementRoom(42L))
                .as("the maximum caps the learned limit")
                .isEqualTo(6);
        assertThat(runPools.measurementRoom(2, null)).isEqualTo(1);
    }
}
