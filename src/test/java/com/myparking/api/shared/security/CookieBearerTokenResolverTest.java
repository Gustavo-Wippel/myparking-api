package com.myparking.api.shared.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

/** O token vem só do cookie, e nunca nas rotas de entrada (T2.2, ADR 0012). */
class CookieBearerTokenResolverTest {

    private final CookieBearerTokenResolver resolver = new CookieBearerTokenResolver();

    @Test
    void readsTheSessionCookie() {
        MockHttpServletRequest request = request("/auth/me");
        request.setCookies(new Cookie("outro", "x"), new Cookie(SessionCookie.NAME, "abc.def.ghi"));

        assertThat(resolver.resolve(request)).isEqualTo("abc.def.ghi");
    }

    @Test
    void ignoresTheAuthorizationHeader() {
        MockHttpServletRequest request = request("/auth/me");
        request.addHeader("Authorization", "Bearer abc.def.ghi");

        assertThat(resolver.resolve(request)).isNull();
    }

    @Test
    void anEmptyCookieIsNoToken() {
        MockHttpServletRequest request = request("/auth/me");
        request.setCookies(new Cookie(SessionCookie.NAME, ""));

        assertThat(resolver.resolve(request)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/auth/login", "/auth/login/tenant", "/auth/password-reset", "/auth/password-reset/confirm"})
    void entryRoutesIgnoreTheCookie(String path) {
        MockHttpServletRequest request = request(path);
        request.setCookies(new Cookie(SessionCookie.NAME, "abc.def.ghi"));

        assertThat(resolver.resolve(request)).isNull();
    }

    private static MockHttpServletRequest request(String path) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        request.setServletPath(path);
        return request;
    }
}
