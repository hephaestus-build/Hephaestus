package de.tum.cit.aet.hephaestus.operations.releases;

import de.tum.cit.aet.hephaestus.evaluation.studies.spi.StudyRelease;
import de.tum.cit.aet.hephaestus.operations.health.metrics.OperationsMetrics;
import de.tum.cit.aet.hephaestus.operations.releases.ReleaseStatusDTO.RunningReleaseDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * The identity every runtime role reports under {@code release} in {@code /actuator/info}. It is what
 * the deployment handed the container from its verified lock env: the JAR carries no version of its
 * own, because release promotion tags an already-built image. Each role also exports it as
 * {@code application_build_info}, so a query can tell which release produced a series.
 */
@Component
public class RunningRelease implements InfoContributor, MeterBinder, StudyRelease {
    /** {@code IMAGE_TAG} as a lock renders it; nine digits per part keeps {@code Version.parse} within int. */
    static final Pattern RELEASE_VERSION =
            Pattern.compile("(?:0|[1-9][0-9]{0,8})\\.(?:0|[1-9][0-9]{0,8})\\.(?:0|[1-9][0-9]{0,8})");

    private static final Pattern COMMIT_VERSION = Pattern.compile("[a-f0-9]{40}");

    private final RunningReleaseDTO identity;

    public RunningRelease(
            @Value("${spring.application.version}") String version,
            ReleaseProperties properties,
            Environment environment) {
        ReleaseChannel channel = RELEASE_VERSION.matcher(version).matches()
                ? ReleaseChannel.RELEASE
                : COMMIT_VERSION.matcher(version).matches() ? ReleaseChannel.COMMIT : ReleaseChannel.DEVELOPMENT;
        identity = new RunningReleaseDTO(
                version,
                channel,
                properties.environment(),
                properties.commit().isEmpty() ? null : properties.commit(),
                properties.image().isEmpty() ? null : properties.image(),
                RuntimeRole.enabled(environment));
    }

    public RunningReleaseDTO get() {
        return identity;
    }

    @Override
    public StudyRelease.Version studyRelease() {
        return new StudyRelease.Version(identity.version(), identity.channel().name(), identity.commit());
    }

    @Override
    public void contribute(Info.Builder builder) {
        builder.withDetail("release", identity);
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder(OperationsMetrics.APPLICATION_BUILD_INFO, () -> 1)
                .description("The release that this process runs; always 1")
                .tag("version", identity.version())
                .tag("channel", identity.channel().name().toLowerCase(Locale.ROOT))
                .register(registry);
    }
}
