package com.myparking.api.platform;

import com.myparking.api.shared.error.ApiException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    /** Uma página das Empresas; {@code status} nulo significa todas. */
    public Page<Tenant> list(TenantStatus status, Pageable pageable) {
        Pageable stable = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                allowedSort(pageable.getSort()).and(TIE_BREAKER));
        return status == null ? repository.findAll(stable) : repository.findByStatus(status, stable);
    }

    /** A Empresa com o histórico de status, ou 404. */
    public Tenant get(UUID id) {
        return repository.findWithStatusHistoryById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "TENANT_NOT_FOUND",
                        "Empresa não encontrada."));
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
