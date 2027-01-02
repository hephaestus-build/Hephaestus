package de.tum.cit.aet.hephaestus.accounts.account.restore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.restore.RestoreHold.Duty;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class RestoreHoldsTest extends BaseUnitTest {
    private static final Instant POINT = Instant.parse("2026-01-01T00:00:00Z");

    private final DatabaseRestoreRepository restores = mock();
    private final List<String> held = new ArrayList<>();

    @ParameterizedTest
    @EnumSource
    void shouldNameADutyThatNoModuleTakes(Duty missing) {
        var others = Arrays.stream(Duty.values())
                .filter(duty -> duty != missing)
                .map(this::hold)
                .toList();

        assertThatThrownBy(() -> holds(others)).hasMessageContaining(missing + " needs one implementation, and has 0");
    }

    @ParameterizedTest
    @EnumSource
    void shouldNameADutyThatTwoModulesTake(Duty twice) {
        var all = new ArrayList<>(Arrays.stream(Duty.values()).map(this::hold).toList());
        all.add(hold(twice));

        assertThatThrownBy(() -> holds(all)).hasMessageContaining(twice + " needs one implementation, and has 2");
    }

    @Test
    void shouldHoldSendsBeforeProviderChanges() {
        when(restores.findLast()).thenReturn(Optional.of(new LastRestore(POINT.plusSeconds(60), POINT)));

        holds(List.of(hold(Duty.PROVIDER_CHANGES), hold(Duty.SENDS))).start();

        assertThat(held).containsExactly("SENDS " + POINT, "PROVIDER_CHANGES " + POINT);
    }

    @Test
    void shouldFailTheStartAndHoldNothingWithoutARecordedRestore() {
        when(restores.findLast()).thenReturn(Optional.empty());
        var holds = holds(Arrays.stream(Duty.values()).map(this::hold).toList());

        assertThatThrownBy(holds::start).hasMessage("Recovery did not record the restore point");

        assertThat(held).isEmpty();
        assertThat(holds.isRunning()).isFalse();
    }

    private RestoreHolds holds(List<RestoreHold> found) {
        return new RestoreHolds(restores, found, new TransactionTemplate(mock(PlatformTransactionManager.class)));
    }

    private RestoreHold hold(Duty duty) {
        return new RestoreHold() {
            @Override
            public Duty duty() {
                return duty;
            }

            @Override
            public void holdAfterRestore(Instant restorePoint) {
                held.add(duty + " " + restorePoint);
            }
        };
    }
}
