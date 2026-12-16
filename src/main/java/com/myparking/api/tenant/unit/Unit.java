package com.myparking.api.tenant.unit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

/**
 * Uma Unidade: um pátio de estacionamento, num endereço, que pertence à Empresa (GLOSSARY). Vive
 * no banco da Empresa, por isso está no pacote {@code tenant} (plano 002, P1): a unidade de
 * persistência das Empresas só enxerga esse pacote.
 *
 * <p>A entrada é normalizada aqui, no domínio, e não no controller: qualquer caminho que crie uma
 * Unidade passa pelas mesmas regras (RN-16 e RN-17).
 */
@Entity
@Table(name = "unit")
public class Unit {

    /**
     * IDENTITY (P2): o Postgres gera o id no INSERT. Consequência conhecida: o Hibernate precisa
     * executar o INSERT na hora do persist para saber o id, e não consegue agrupar INSERTs em lote.
     * Para uma Unidade por vez, isso não importa.
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, length = 200)
    private String address;

    @Column(nullable = false, length = 100)
    private String city;

    @Column(nullable = false, length = 2)
    private String state;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * A Política de lotação (GLOSSARY; ADR 0023): com a Unidade lotada, o Check-in é recusado ({@code false},
     * o padrão) ou passa acima da Capacidade ({@code true}).
     */
    @Column(name = "over_capacity_allowed", nullable = false)
    private boolean overCapacityAllowed;

    /** Para o Hibernate, que cria a instância vazia e preenche os campos ao ler do banco. */
    protected Unit() {
    }

    /** {@code now} vem do Clock da aplicação (T1.1), e não de {@code Instant.now()}: testável. */
    public Unit(String name, String address, String city, String state, Instant now) {
        this.createdAt = Objects.requireNonNull(now);
        update(name, address, city, state, now);
    }

    /**
     * Substitui nome e endereço (T2.2), com as mesmas normalizações do cadastro. Não há controle de
     * edições simultâneas: a última gravação vence (decisão da T2.2, D34 da análise).
     */
    public void update(String name, String address, String city, String state, Instant now) {
        this.name = normalizeName(name);
        this.address = address.strip();
        this.city = city.strip();
        this.state = state.strip().toUpperCase(Locale.ROOT); // "sc" → "SC" (decisão 3 da T2.1)
        this.updatedAt = Objects.requireNonNull(now);
    }

    /** Sem espaços nas pontas; maiúsculas e minúsculas ficam como foram digitadas (RN-16). */
    public static String normalizeName(String name) {
        return name.strip();
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getAddress() {
        return address;
    }

    public String getCity() {
        return city;
    }

    public String getState() {
        return state;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public boolean isOverCapacityAllowed() {
        return overCapacityAllowed;
    }

    /** O Gestor escolhe a Política de lotação no cadastro e na edição da Unidade. */
    public void changeOverCapacityPolicy(boolean allowed) {
        this.overCapacityAllowed = allowed;
    }
}
