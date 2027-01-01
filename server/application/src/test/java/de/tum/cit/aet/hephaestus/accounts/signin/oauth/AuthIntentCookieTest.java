package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AuthIntentCookieTest extends BaseUnitTest {

    private static final byte[] KEY = "0123456789abcdef0123456789abcdef".getBytes(UTF_8);
    private static final Instant T0 = Instant.parse("2026-06-01T00:00:00Z");

    private static AuthIntentCookie at(Instant when) {
        return new AuthIntentCookie(KEY, Clock.fixed(when, ZoneOffset.UTC));
    }

    private static Cookie seal(AuthIntentCookie.Intent intent) {
        MockHttpServletResponse res = new MockHttpServletResponse();
        new AuthIntentCookie(KEY).write(res, intent);
        Cookie cookie = res.getCookie(AuthIntentCookie.COOKIE_NAME);
        assertNotNull(cookie);
        return cookie;
    }

    private static AuthIntentCookie.@Nullable Intent readBack(AuthIntentCookie reader, Cookie cookie) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setCookies(cookie);
        return reader.read(req);
    }

    private static AuthIntentCookie.Intent intentAt(long issuedAtMillis) {
        return new AuthIntentCookie.Intent("ws", "/x", AuthIntentCookie.Intent.Mode.LOGIN, null, issuedAtMillis, null);
    }

    private static Cookie confirmation() {
        var response = new MockHttpServletResponse();
        at(T0).writeConfirmation(response, 42L, 17L, "Temporary handle");
        Cookie cookie = response.getCookies()[0];
        assertThat(cookie.getValue()).doesNotContain("Temporary handle");
        assertThat(cookie.getPath()).isEqualTo("/api/user/identities");
        assertThat(cookie.getMaxAge()).isEqualTo(300);
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getSecure()).isTrue();
        assertThat(cookie.getAttribute("SameSite")).isEqualTo("Lax");
        return cookie;
    }

    private static AuthIntentCookie.@Nullable Confirmation consume(Cookie cookie, long account, Instant time) {
        var request = new MockHttpServletRequest();
        request.setCookies(cookie);
        var response = new MockHttpServletResponse();
        var result = at(time).takeConfirmation(request, response, account);
        var cleared = response.getCookie(cookie.getName());
        assertNotNull(cleared);
        assertThat(cleared.getPath()).isEqualTo(cookie.getPath());
        assertThat(cleared.getMaxAge()).isZero();
        assertThat(cleared.getValue()).isEmpty();
        assertThat(request.getSession(false)).isNull();
        return result;
    }

    @Test
    void copiedIntentAndConfirmationCannotCrossHostsOrFollowAReassignedHost() {
        var issuing = new OrganizationContext(1, "a.example.test", true);
        var intent = issuing.bind().call(() -> seal(intentAt(T0.toEpochMilli())));
        var confirmed = issuing.bind().call(AuthIntentCookieTest::confirmation);
        issuing.bind().run(() -> {
            assertThat(readBack(at(T0), intent)).isNotNull();
            assertThat(consume(confirmed, 42L, T0)).isNotNull();
        });
        for (var target : new OrganizationContext[] {
            new OrganizationContext(1, "b.example.test", true), new OrganizationContext(2, "a.example.test", false)
        }) {
            target.bind().run(() -> {
                assertThat(readBack(at(T0), intent)).isNull();
                assertThat(consume(confirmed, 42L, T0)).isNull();
            });
        }
    }

    @Test
    void anotherReplicaCanReadTheConfirmationOnceForTheLinkedRow() {
        var message = consume(confirmation(), 42L, T0.plusSeconds(299));
        assertNotNull(message);
        assertThat(message.forIdentity(17L)).isEqualTo("Temporary handle");
        assertThat(message.forIdentity(18L)).isNull();
        assertThat(message.toString()).doesNotContain("Temporary handle");
        assertThat(at(T0.plusSeconds(299))
                        .takeConfirmation(new MockHttpServletRequest(), new MockHttpServletResponse(), 42L))
                .isNull();
    }

    @Test
    void anotherAccountCannotReadTheConfirmationAndClearsIt() {
        assertThat(consume(confirmation(), 43L, T0)).isNull();
    }

    @Test
    void expiredConfirmationIsClearedWithoutReturningAHandle() {
        assertThat(consume(confirmation(), 42L, T0.plusSeconds(300))).isNull();
    }

    @Test
    void confirmationRejectsAnIntentSealedWithTheSameKey() {
        Cookie cookie = confirmation();
        cookie.setValue(seal(intentAt(T0.toEpochMilli())).getValue());
        assertThat(consume(cookie, 42L, T0)).isNull();
    }

    @Test
    void freshCookie_roundTrips() {
        Cookie cookie = seal(intentAt(T0.toEpochMilli()));
        AuthIntentCookie.Intent read = readBack(at(T0), cookie);
        assertThat(read).isNotNull();
        assertThat(read.workspaceSlug()).isEqualTo("ws");
        assertThat(read.returnTo()).isEqualTo("/x");
        assertThat(read.mode()).isEqualTo(AuthIntentCookie.Intent.Mode.LOGIN);
    }

    @Test
    void cookieJustWithinTtl_returnsIntent() {
        Cookie cookie = seal(intentAt(T0.toEpochMilli()));
        assertThat(readBack(at(T0.plusSeconds(599)), cookie)).isNotNull();
    }

    @Test
    void cookieAtTtlBoundary_returnsIntent() {
        Cookie cookie = seal(intentAt(T0.toEpochMilli()));
        assertThat(readBack(at(T0.plusSeconds(600)), cookie)).isNotNull();
    }

    @Test
    void cookieOlderThanTtl_returnsNull() {
        Cookie cookie = seal(intentAt(T0.toEpochMilli()));
        assertThat(readBack(at(T0.plusSeconds(600).plusMillis(1)), cookie)).isNull();
    }

    @Test
    void futureDatedCookie_returnsNull() {
        Cookie cookie = seal(intentAt(T0.toEpochMilli()));
        assertThat(readBack(at(T0.minusMillis(1)), cookie)).isNull();
    }

    @Test
    void writesHardenedCookieWithFreshCiphertext() {
        AuthIntentCookie writer = at(T0);
        AuthIntentCookie.Intent intent = intentAt(T0.toEpochMilli());
        MockHttpServletResponse first = new MockHttpServletResponse();
        MockHttpServletResponse second = new MockHttpServletResponse();

        writer.write(first, intent);
        writer.write(second, intent);

        Cookie cookie = first.getCookie(AuthIntentCookie.COOKIE_NAME);
        Cookie secondCookie = second.getCookie(AuthIntentCookie.COOKIE_NAME);
        assertThat(cookie).isNotNull();
        assertThat(secondCookie).isNotNull();
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getSecure()).isTrue();
        assertThat(cookie.getPath()).isEqualTo("/");
        assertThat(cookie.getMaxAge()).isEqualTo(600);
        assertThat(cookie.getAttribute("SameSite")).isEqualTo("Lax");
        assertThat(cookie.getValue()).isNotEqualTo(secondCookie.getValue());
    }

    @Test
    void clearsWithAnExpiredHardenedCookie() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        at(T0).clear(response);

        Cookie cookie = response.getCookie(AuthIntentCookie.COOKIE_NAME);
        assertThat(cookie).isNotNull();
        assertThat(cookie.getValue()).isEmpty();
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getSecure()).isTrue();
        assertThat(cookie.getPath()).isEqualTo("/");
        assertThat(cookie.getMaxAge()).isZero();
        assertThat(cookie.getAttribute("SameSite")).isEqualTo("Lax");
    }

    @Test
    void legacyCookieWithoutIssuedAt_isTreatedAsStale() {
        Cookie cookie = seal(intentAt(0L));
        assertThat(readBack(at(T0), cookie)).isNull();
    }

    @Test
    void tamperedCookie_returnsNull() {
        Cookie cookie = seal(intentAt(T0.toEpochMilli()));
        String v = cookie.getValue();
        Cookie tampered = new Cookie(AuthIntentCookie.COOKIE_NAME, (v.charAt(0) == 'A' ? 'B' : 'A') + v.substring(1));
        assertThat(readBack(at(T0), tampered)).isNull();
    }
}
