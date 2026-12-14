package com.myparking.api.tenant.unit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** O alcance do Operador (RN-15): só ele tem restrição, lida no banco da Empresa a cada chamada. */
class UnitScopeTest {

    private static final UUID OPERATOR = UUID.randomUUID();

    private final OperatorUnitRepository assignments = mock(OperatorUnitRepository.class);
    private final UnitScope scope = new UnitScope(assignments);

    @AfterEach
    void clearTheSession() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theOperatorReachesOnlyHisUnitsAndTheOthersAreNotFound() {
        signIn("OPERATOR");
        when(assignments.findUnitIdsByUserId(OPERATOR)).thenReturn(Set.of(1L, 3L));

        assertThat(scope.restriction()).contains(Set.of(1L, 3L));
        assertThat(scope.reaches(3L)).isTrue();
        assertThat(scope.reaches(2L)).isFalse();
        assertThatThrownBy(() -> scope.require(2L)).isInstanceOf(UnitNotFoundException.class);
    }

    @Test
    void theOtherRolesReachEveryUnitWithoutAQuery() {
        for (String role : List.of("MANAGER", "CONSULTANT")) {
            signIn(role);

            assertThat(scope.restriction()).as(role).isEmpty();
            assertThat(scope.reaches(42L)).as(role).isTrue();
        }
        verifyNoInteractions(assignments);
    }

    @Test
    void withoutASessionThereIsNoRestriction() {
        // O que roda fora de uma requisição (a subida da API) não tem Perfil: as rotas HTTP exigem Sessão.
        assertThat(scope.restriction()).isEmpty();
    }

    private static void signIn(String role) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "HS256").subject(OPERATOR.toString())
                .claim("role", role).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }
}
