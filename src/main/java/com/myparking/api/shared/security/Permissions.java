package com.myparking.api.shared.security;

/**
 * A matriz de permissões (RN-14) em expressões do {@code @PreAuthorize} (P4): cada constante é um conjunto
 * de Perfis, e cada rota diz qual pede, ao lado do código.
 *
 * <p>Constantes, e não meta-anotações ({@code @IsManager}), que o Spring Security também aceita: com a
 * constante, a anotação da rota continua sendo o {@code @PreAuthorize} que se conhece, e a regra está a um
 * clique. Uma anotação no método substitui a da classe (não soma), como diz a documentação.
 *
 * <p>O Admin numa Empresa entra com o Perfil de Gestor (RN-16, T4.1); na "Plataforma",
 * {@code PLATFORM_ADMIN}, que não alcança rota nenhuma de Empresa (a Sessão não tem Empresa).
 */
public final class Permissions {

    /** Unidades e Tabela de preços (criar, editar, definir) e a equipe (RN-09): só o Gestor. */
    public static final String MANAGER = "hasRole('MANAGER')";

    /** Check-in e Checkout: quem trabalha no pátio. O Consultor só vê (RN-14). */
    public static final String WORKS_THE_LOT = "hasAnyRole('MANAGER', 'OPERATOR')";

    /** Ver Unidades, Tabelas de preços, Estadias e o catálogo: qualquer Perfil da Empresa. */
    public static final String TENANT_MEMBER = "hasAnyRole('MANAGER', 'OPERATOR', 'CONSULTANT')";

    /** O cadastro de Empresas: só o Admin, na "Plataforma". */
    public static final String PLATFORM_ADMIN = "hasRole('PLATFORM_ADMIN')";

    private Permissions() {
    }
}
