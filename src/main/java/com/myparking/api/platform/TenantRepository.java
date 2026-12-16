package com.myparking.api.platform;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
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

    Optional<Tenant> findBySlug(String slug);

    /**
     * Projeção para o TenantFilter (T3.2): o tipo de retorno é um record, então o Spring Data
     * busca só as colunas dele (projeção por classe), e não a entidade inteira. Vai ao banco em
     * toda requisição de Empresa (sem cache, revisão da D10): é uma consulta pelo índice único do slug.
     */
    Optional<TenantStatusView> findStatusViewBySlug(String slug);

    /** As Empresas de uma lista de ids (os Vínculos de um Usuário), em ordem de nome (login, T4.1). */
    List<TenantOptionView> findOptionViewsByIdInOrderByName(Collection<UUID> ids);

    /** As Empresas num status, em ordem de nome: a escolha do Admin no login (T4.1). */
    List<TenantOptionView> findOptionViewsByStatusOrderByName(TenantStatus status);

    /** Uma Empresa para o segundo passo do login (T4.1). */
    Optional<TenantOptionView> findOptionViewBySlug(String slug);

    /** Projeção para criar o pool de uma Empresa (T3.3): dados de conexão e a senha cifrada. */
    Optional<TenantConnectionView> findConnectionViewBySlug(String slug);

    /** As Empresas num status, com os dados de conexão, em ordem de slug (migrations na subida, T3.4). */
    List<TenantConnectionView> findConnectionViewsByStatusOrderBySlug(TenantStatus status);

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
}
