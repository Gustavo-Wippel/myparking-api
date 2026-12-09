package com.myparking.api.platform;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Cadastro das Empresas no autenticador. Os métodos são derivados do nome: o Spring Data gera o
 * JPQL a partir dele, com os valores sempre por parâmetro.
 */
public interface TenantRepository extends JpaRepository<Tenant, UUID> {

    boolean existsBySlug(String slug);

    boolean existsByCnpj(String cnpj);

    /**
     * Uma página das Empresas com o status pedido. Com {@link Pageable}, o Spring Data gera duas
     * consultas: a da página ({@code order by ... offset ? rows fetch first ? rows only}) e um
     * {@code select count(*)} com o mesmo filtro, para o total.
     */
    Page<Tenant> findByStatus(TenantStatus status, Pageable pageable);

    /**
     * A Empresa já com o histórico carregado, num único {@code select ... left join}. O histórico
     * é LAZY e o open-in-view está desligado: sem o {@code @EntityGraph}, ler o histórico depois
     * que a transação terminou lança {@code LazyInitializationException}. O texto entre "find" e
     * "By" é livre: só documenta o que o método traz.
     */
    @EntityGraph(attributePaths = "statusHistory")
    Optional<Tenant> findWithStatusHistoryById(UUID id);

    /** Empresas num status desde antes de um instante (T2.6: PROVISIONING interrompido). */
    List<Tenant> findByStatusAndUpdatedAtBefore(TenantStatus status, Instant cutoff);
}
