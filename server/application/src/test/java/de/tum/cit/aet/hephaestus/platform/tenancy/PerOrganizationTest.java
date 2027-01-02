package de.tum.cit.aet.hephaestus.platform.tenancy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class PerOrganizationTest extends BaseUnitTest {
    private static final OrganizationContext FIRST = new OrganizationContext(1, "first.example", true);
    private static final OrganizationContext SECOND = new OrganizationContext(2, "second.example", false);

    private final AtomicLong nanos = new AtomicLong();
    private final PerOrganization<String> cursor = new PerOrganization<>(() -> "start", nanos::get);

    @Test
    void shouldForgetAnOrganizationThatNoPassVisitedForADay() {
        FIRST.bind().run(() -> cursor.set("first"));
        SECOND.bind().run(() -> cursor.set("second"));

        nanos.addAndGet(Duration.ofHours(23).toNanos());
        assertThat(FIRST.bind().call(cursor::current)).isEqualTo("first");
        nanos.addAndGet(Duration.ofHours(2).toNanos());

        assertThat(FIRST.bind().call(cursor::current)).isEqualTo("first");
        assertThat(SECOND.bind().call(cursor::current)).isEqualTo("start");
    }
}
