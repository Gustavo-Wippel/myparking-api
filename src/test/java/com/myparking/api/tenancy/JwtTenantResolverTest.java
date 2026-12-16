package com.myparking.api.tenancy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** A Empresa vem só da claim {@code tenant} do JWT já conferido (T4.2). */
class JwtTenantResolverTest {

    private final JwtTenantResolver resolver = new JwtTenantResolver();

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theTenantComesFromTheClaim() {
        authenticate(jwt("demo-a"));

        assertThat(resolver.resolve(new MockHttpServletRequest())).contains("demo-a");
    }

    @Test
    void aHeaderOrParameterNamingAnotherTenantIsIgnored() {
        authenticate(jwt("demo-a"));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Tenant-ID", "demo-b");
        request.addParameter("tenant", "demo-b");

        assertThat(resolver.resolve(request)).contains("demo-a");
    }

    @Test
    void aPlatformSessionHasNoTenant() {
        authenticate(jwt(null));

        assertThat(resolver.resolve(new MockHttpServletRequest())).isEmpty();
    }

    @Test
    void withoutAnyAuthenticationThereIsNoTenant() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Tenant-ID", "demo-a");

        assertThat(resolver.resolve(request)).isEmpty();
    }

    @Test
    void anotherKindOfAuthenticationHasNoTenant() {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("x", "y"));

        assertThat(resolver.resolve(new MockHttpServletRequest())).isEmpty();
    }

    private static Jwt jwt(String tenant) {
        Jwt.Builder builder = Jwt.withTokenValue("token").header("alg", "HS256").subject("user")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));
        if (tenant != null) {
            builder.claim("tenant", tenant);
        } else {
            builder.claim("role", "PLATFORM_ADMIN");
        }
        return builder.build();
    }

    private static void authenticate(Jwt jwt) {
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }
}
