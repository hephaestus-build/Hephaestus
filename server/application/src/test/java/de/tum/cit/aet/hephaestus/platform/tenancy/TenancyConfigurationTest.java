package de.tum.cit.aet.hephaestus.platform.tenancy;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class TenancyConfigurationTest extends BaseUnitTest {

    @ParameterizedTest
    @ValueSource(strings = {"log", "off", "throw"})
    void shouldRefuseUnguardedReadsRegardlessOfTheFormerSetting(String setting) {
        WorkspaceScopedTables tables = mock(WorkspaceScopedTables.class);
        when(tables.isScoped("practice")).thenReturn(true);
        new ApplicationContextRunner()
                .withUserConfiguration(TenancyConfiguration.class)
                .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                .withBean(WorkspaceScopedTables.class, () -> tables)
                .withPropertyValues("hephaestus.tenancy.enforcement=" + setting)
                .run(context -> {
                    var inspector = context.getBean(WorkspaceStatementInspector.class);
                    assertThatThrownBy(() -> inspector.inspect("select title from practice"))
                            .isInstanceOf(TenancyViolationException.class);
                });
    }
}
