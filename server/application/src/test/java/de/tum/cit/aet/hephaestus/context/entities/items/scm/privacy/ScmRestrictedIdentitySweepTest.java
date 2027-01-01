package de.tum.cit.aet.hephaestus.context.entities.items.scm.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.events.ItemEventPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureRequestRows;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Connection;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

class ScmRestrictedIdentitySweepTest extends BaseUnitTest {
    @Test
    void queuedWritesShareAPassOnlyInTheirOwnOrganization() throws Exception {
        var first = new OrganizationContext(1, "first.example.org", true);
        var second = new OrganizationContext(2, "second.example.org", false);
        var requests = mock(ErasureRequestRows.class);
        var source = mock(DataSource.class);
        when(source.getConnection()).thenAnswer(call -> mock(Connection.class));
        var readers = new LinkedBlockingQueue<Long>();
        var release = new CountDownLatch(1);
        when(requests.erasedWithoutTeam()).thenAnswer(call -> {
            readers.add(
                    TransactionSynchronizationManager.isActualTransactionActive()
                            ? OrganizationJobs.requireCurrent().id()
                            : 0L);
            release.await();
            return List.of();
        });
        var mapper = JsonMapper.shared();
        var sweep = new ScmRestrictedIdentitySweep(
                mock(),
                new ScmPersonDataCatalog(mock(), mapper, mock(), mock()),
                new ItemEventPersonDataCatalog(mock(), mapper),
                List.of(),
                mock(),
                mock(),
                requests,
                new DataSourceTransactionManager(source),
                new SimpleMeterRegistry(),
                Clock.systemUTC());
        try {
            first.bind().run(sweep::writeAdmitted);
            assertThat(readers.poll(5, TimeUnit.SECONDS)).isEqualTo(1L);
            first.bind().run(sweep::writeAdmitted);
            first.bind().run(sweep::writeAdmitted);
            second.bind().run(sweep::writeAdmitted);
            release.countDown();
            assertThat(readers.poll(5, TimeUnit.SECONDS)).isEqualTo(1L);
            assertThat(readers.poll(5, TimeUnit.SECONDS)).isEqualTo(2L);
        } finally {
            release.countDown();
            sweep.stop();
        }
    }
}
