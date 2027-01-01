package de.tum.cit.aet.hephaestus.practices.practice;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import org.junit.jupiter.api.Test;

class ItemKindsAgreementTest extends BaseUnitTest {
    @Test
    void itemKindsAreOpenDomainNames() {
        assertThat(new ItemKind("github.pull_request").value()).isEqualTo("github.pull_request");
        assertThat(new ItemKind("example.change").value()).isEqualTo("example.change");
    }
}
