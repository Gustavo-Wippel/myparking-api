package com.myparking.api.platform;

import com.myparking.api.shared.error.ApiException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TenantQueryServiceTest {

    private final TenantRepository repository = mock(TenantRepository.class);
    private final TenantQueryService service = new TenantQueryService(repository);

    @Test
    void semFiltrosListaTodasComOIdComoDesempate() {
        when(repository.findAll(anySpecification(), any(Pageable.class))).thenReturn(Page.empty());

        service.list(null, "  ", PageRequest.of(2, 10, Sort.by(Sort.Direction.DESC, "createdAt")));

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findAll(anySpecification(), captor.capture());
        Pageable used = captor.getValue();
        assertThat(used.getPageNumber()).isEqualTo(2);
        assertThat(used.getPageSize()).isEqualTo(10);
        assertThat(used.getSort()).isEqualTo(Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by("id")));
    }

    @Test
    void recusaOrdenacaoForaDaAllowlist() {
        for (String property : new String[]{"encryptedDbPassword", "dbUser", "inexistente"}) {
            assertThatThrownBy(() -> service.list(null, null, PageRequest.of(0, 20, Sort.by(property))))
                    .isInstanceOfSatisfying(ApiException.class, ex -> {
                        assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(ex.getCode()).isEqualTo("INVALID_SORT");
                        assertThat(ex.getBody().getDetail()).doesNotContain(property);
                    });
        }
        verify(repository, never()).findAll(anySpecification(), any(Pageable.class));
    }

    @Test
    void idInexistenteDa404() {
        UUID id = UUID.randomUUID();
        when(repository.findWithStatusHistoryById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(id))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(ex.getCode()).isEqualTo("TENANT_NOT_FOUND");
                });
    }

    /** O que cada filtro faz no SQL fica no TenantSearchIT, contra um PostgreSQL de verdade. */
    @SuppressWarnings("unchecked")
    private static Specification<Tenant> anySpecification() {
        return any(Specification.class);
    }
}
