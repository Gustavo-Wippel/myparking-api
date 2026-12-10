package com.myparking.api.platform;

/**
 * Status de uma Empresa no cadastro da plataforma (ADR 0006).
 *
 * <pre>
 * PROVISIONING ──► ACTIVE ◄──► SUSPENDED
 *       │   ▲                     ▲
 *       ▼   │ (reprocessar)       │
 *     FAILED ─────────────────────┘
 * </pre>
 *
 * Gravado no banco pelo NOME (EnumType.STRING): renomear uma constante exige uma migration.
 */
public enum TenantStatus {
    /** Banco e usuário sendo criados; ainda não atende requisições. */
    PROVISIONING,
    /** Única situação em que a Empresa atende requisições. */
    ACTIVE,
    /** Acesso bloqueado por decisão de negócio; os dados são preservados. */
    SUSPENDED,
    /** O provisionamento falhou; pode ser reprocessado ou suspenso. */
    FAILED
}
