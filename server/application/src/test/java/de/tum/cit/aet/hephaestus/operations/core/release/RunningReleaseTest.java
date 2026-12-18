package de.tum.cit.aet.hephaestus.operations.core.release;

import static de.tum.cit.aet.hephaestus.operations.core.release.ReleaseFixtures.COMMIT;
import static de.tum.cit.aet.hephaestus.operations.core.release.ReleaseFixtures.ENVIRONMENT;
import static de.tum.cit.aet.hephaestus.operations.core.release.ReleaseFixtures.IMAGE;
import static de.tum.cit.aet.hephaestus.operations.core.release.ReleaseFixtures.running;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.operations.metrics.OperationsMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.info.Info;
import org.springframework.mock.env.MockEnvironment;

@Tag("unit")
class RunningReleaseTest {
    @Test
    void shouldReportReleaseChannelWithLockIdentityWhenVersionIsReleaseTag() {
        var identity = running("1.2.3").get();
        assertThat(identity.version()).isEqualTo("1.2.3");
        assertThat(identity.channel()).isEqualTo(ReleaseChannel.RELEASE);
        assertThat(identity.commit()).isEqualTo(COMMIT);
        assertThat(identity.image()).isEqualTo(IMAGE);
        assertThat(identity.environment()).isEqualTo(ENVIRONMENT);
    }

    @Test
    void shouldReportCommitChannelWhenDeploymentFollowsDefaultBranch() {
        assertThat(running(COMMIT).get().channel()).isEqualTo(ReleaseChannel.COMMIT);
    }

    @Test
    void shouldReportDevelopmentChannelWhenVersionIsPlaceholderOrUnbounded() {
        for (String version : new String[] {"0.0.0-development", "DEV", "v1.2.3", "1.2.3-rc.1", "01.2.3", "1.0"}) {
            assertThat(running(version).get().channel()).as(version).isEqualTo(ReleaseChannel.DEVELOPMENT);
        }
    }

    @Test
    void shouldOmitIdentityAndListOnlyEnabledRolesAndContributeToActuatorInfo() {
        var environment = new MockEnvironment();
        var running =
                new RunningRelease("0.0.0-development", new ReleaseProperties("", "", true, "local", ""), environment);
        assertThat(running.get().commit()).isNull();
        assertThat(running.get().image()).isNull();
        assertThat(running.get().roles()).containsExactly(RuntimeRole.SERVER);
        var info = new Info.Builder();
        running.contribute(info);
        assertThat(info.build().getDetails()).containsEntry("release", running.get());
    }

    @Test
    void shouldExportTheRunningReleaseAsOneBuildInfoSeries() {
        var registry = new SimpleMeterRegistry();
        running("1.2.3").bindTo(registry);
        assertThat(registry.get(OperationsMetrics.APPLICATION_BUILD_INFO)
                        .tag("version", "1.2.3")
                        .tag("channel", "release")
                        .gauge()
                        .value())
                .isEqualTo(1);
        assertThat(registry.find(OperationsMetrics.APPLICATION_BUILD_INFO).gauges())
                .hasSize(1);
    }
}
