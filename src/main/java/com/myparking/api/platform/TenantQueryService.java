package com.myparking.api.platform;

import com.myparking.api.shared.error.ApiException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Leituras do cadastro de Empresas para a plataforma (T2.5c). Só toca o autenticador (RF-07).
 *
 * <p>{@code readOnly = true}: o Hibernate não faz o dirty checking no fim (não há o que gravar) e
 * o driver avisa o Postgres de que a transação é só de leitura. Aqui o {@code @Transactional}
 * funciona porque os métodos são chamados de fora (pelo controller), passando pelo proxy.
 */
@Service
@Transactional(transactionManager = "authTransactionManager", readOnly = true)
public class TenantQueryService {

    /**
     * Campos pelos quais a lista pode ser ordenada (allowlist). Sem ela, o cliente poderia ordenar
     * por qualquer atributo da entidade, inclusive a senha cifrada e o login do banco; e um nome
     * inexistente viraria um 500 (PropertyReferenceException).
     */
    static final List<String> SORTABLE = List.of("name", "slug", "status", "createdAt", "updatedAt");

    /**
     * Desempate: com OFFSET, uma ordem com valores repetidos (ex.: status) não é estável entre
     * consultas, e uma Empresa pode aparecer em duas páginas ou em nenhuma. O id é único.
     */
    private static final Sort TIE_BREAKER = Sort.by("id");

    private final TenantRepository repository;

    public TenantQueryService(TenantRepository repository) {
        this.repository = repository;
    }

    /**
     * Uma página das Empresas. Os filtros são opcionais e se somam (plano 004, T1.4): {@code status} nulo
     * significa todos os status; {@code query} nulo ou em branco, sem busca.
     *
     * <p>Com {@link Pageable}, o Spring Data gera duas consultas com o mesmo {@code where}: a da página
     * ({@code order by ... offset ? rows fetch first ? rows only}) e um {@code select count(*)}, para o total.
     */
    public Page<Tenant> list(TenantStatus status, String query, Pageable pageable) {
        Pageable stable = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                allowedSort(pageable.getSort()).and(TIE_BREAKER));
        List<Specification<Tenant>> filters = new ArrayList<>();
        if (status != null) {
            filters.add(TenantSpecifications.hasStatus(status));
        }
        if (query != null && !query.isBlank()) {
            filters.add(TenantSpecifications.matches(query.strip()));
        }
        return repository.findAll(Specification.allOf(filters), stable);
    }

    /** A Empresa com o histórico de status, ou 404. */
    public Tenant get(UUID id) {
        return repository.findWithStatusHistoryById(id)
                .orElseThrow(TenantNotFoundException::new);
    }

    /**
     * Recusa qualquer campo fora da allowlist. A mensagem não repete o valor recebido: ele vem da
     * URL e iria para o log (uma quebra de linha nele forjaria linhas de log).
     */
    private static Sort allowedSort(Sort sort) {
        for (Sort.Order order : sort) {
            if (!SORTABLE.contains(order.getProperty())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SORT",
                        "Ordenação não suportada. Campos aceitos: " + String.join(", ", SORTABLE) + ".");
            }
        }
        return sort;
    }
}
