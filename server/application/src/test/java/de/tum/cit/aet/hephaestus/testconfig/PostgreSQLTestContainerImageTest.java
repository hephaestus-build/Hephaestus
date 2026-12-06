package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PostgreSQLTestContainerImageTest {

    private final List<String> builds = new ArrayList<>();

    private String build() {
        builds.add("built");
        return "localhost/testcontainers/postgres:built";
    }

    @Test
    void shouldUseTheResolvedImageWhenItIsLocal() {
        String image = PostgreSQLTestContainer.image("heph-postgres-test:6b29ad22b484", name -> true, this::build);

        assertThat(image).isEqualTo("heph-postgres-test:6b29ad22b484");
        assertThat(builds).isEmpty();
    }

    @Test
    void shouldBuildTheDockerfileWhenTheResolvedImageIsNotLocal() {
        List<String> looked = new ArrayList<>();

        String image = PostgreSQLTestContainer.image(
                "heph-postgres-test:6b29ad22b484",
                name -> {
                    looked.add(name);
                    return false;
                },
                this::build);

        assertThat(looked).containsExactly("heph-postgres-test:6b29ad22b484");
        assertThat(image).isEqualTo("localhost/testcontainers/postgres:built");
        assertThat(builds).hasSize(1);
    }

    @Test
    void shouldBuildTheDockerfileWithoutLookingWhenNoImageIsResolved() {
        String image = PostgreSQLTestContainer.image(
                "",
                name -> {
                    throw new AssertionError("no lookup without a resolved image");
                },
                this::build);

        assertThat(image).isEqualTo("localhost/testcontainers/postgres:built");
        assertThat(builds).hasSize(1);
    }
}
