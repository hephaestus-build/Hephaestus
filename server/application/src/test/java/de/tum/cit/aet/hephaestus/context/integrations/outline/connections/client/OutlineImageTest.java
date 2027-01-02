package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class OutlineImageTest extends BaseUnitTest {
    private static final String ORIGIN = "https://outline.example.org";
    private static final String FILE = "/api/files.get?sig=temporary";
    private static final UUID ID = UUID.fromString("74a939c9-bc1a-442f-9756-af5dfed11145");

    private static ClientResponse found(String target) {
        return ClientResponse.create(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, target)
                .build();
    }

    private static ItemParts.ImageRead read(ClientResponse file) {
        var client = OutlineClientFixture.client(
                request -> {
                    if (HttpMethod.POST.equals(request.method())) {
                        assertThat(request.url().getPath()).isEqualTo("/api/attachments.redirect");
                        assertThat(request.headers().containsHeader(HttpHeaders.AUTHORIZATION))
                                .isTrue();
                        return Mono.just(found(FILE));
                    }
                    assertThat(request.method()).isEqualTo(HttpMethod.GET);
                    assertThat(request.url().toString()).isEqualTo(ORIGIN + FILE);
                    assertThat(request.headers().containsHeader(HttpHeaders.AUTHORIZATION))
                            .isFalse();
                    return Mono.just(file);
                },
                ORIGIN);
        return client.image(ORIGIN, "key", ID);
    }

    private static ClientResponse image(String type, byte[] content) {
        var buffers = DefaultDataBufferFactory.sharedInstance;
        return ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, type)
                .body(Flux.just(buffers.wrap(content)))
                .build();
    }

    @Test
    void neverForwardsTheKeyAndRequiresTheDeclaredImageType() {
        byte[] png = {(byte) 137, 80, 78, 71, 13, 10, 26, 10, 0};
        var result = (ItemParts.Image) read(image("image/png", png));
        assertThat(result.bytes()).containsExactly(png);
        assertThat(read(image("image/jpeg", png))).isEqualTo(Gap.UNAVAILABLE);
        assertThat(read(image("image/svg+xml", png))).isEqualTo(Gap.UNSUPPORTED);
        assertThat(read(found(FILE))).isEqualTo(Gap.UNAVAILABLE);
    }

    @Test
    void enforcesTheSizeLimitWithoutAContentLength() {
        assertThat(read(image("image/png", new byte[ItemParts.MAX_IMAGE_BYTES + 1])))
                .isEqualTo(Gap.TOO_LARGE);
    }

    @Test
    void refusesAnAttachmentAfterAccessIsLost() {
        var client = OutlineClientFixture.client(
                request -> Mono.just(ClientResponse.create(HttpStatus.FORBIDDEN).build()), ORIGIN);
        assertThat(client.image(ORIGIN, "key", ID)).isEqualTo(Gap.REFUSED);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://other.example.org/image",
                "http://outline.example.org/image",
                "//other.example.org/file",
                "https://[bad",
                "https://user@outline.example.org/file",
                "https://outline.example.org:8443/file"
            })
    void refusesAnUntrustedRedirectBeforeMakingAnotherRequest(String target) {
        var calls = new AtomicInteger();
        var client = OutlineClientFixture.client(
                request -> {
                    calls.incrementAndGet();
                    return Mono.just(found(target));
                },
                ORIGIN);
        assertThat(client.image(ORIGIN, "key", ID)).isEqualTo(Gap.REFUSED);
        assertThat(calls.get()).isEqualTo(1);
    }
}
