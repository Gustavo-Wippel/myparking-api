package com.myparking.api.tenancy;

import com.myparking.api.tenant.unit.UnitService;
import com.myparking.api.tenant.unit.dto.UnitRequest;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionAttribute;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A {@link TenantTransactional} abre a transação no banco da EMPRESA. Este teste existe porque o erro
 * que ela evita é silencioso: com um {@code @Transactional} sem nome, a API continuaria funcionando
 * (cada método do repositório abriria a própria transação no banco da Empresa), só que sem uma
 * transação em volta do método inteiro. Nenhum teste de comportamento perceberia.
 *
 * <p>Aqui se pergunta ao Spring o que ELE lê nas anotações: o mesmo
 * {@link AnnotationTransactionAttributeSource} que o proxy de transação usa.
 */
class TenantTransactionalTest {

    private final AnnotationTransactionAttributeSource source = new AnnotationTransactionAttributeSource();

    @Test
    void writesRunInATransactionOfTheTenantDatabase() throws Exception {
        TransactionAttribute create = attributeOf("create", UnitRequest.class);
        TransactionAttribute update = attributeOf("update", long.class, UnitRequest.class);

        assertThat(create.getQualifier()).isEqualTo("tenantTransactionManager");
        assertThat(create.isReadOnly()).isFalse();
        assertThat(update.getQualifier()).isEqualTo("tenantTransactionManager");
        assertThat(update.isReadOnly()).isFalse();
    }

    @Test
    void readsAreReadOnlyAndAlsoInTheTenantDatabase() throws Exception {
        TransactionAttribute list = attributeOf("list");
        TransactionAttribute get = attributeOf("get", long.class);

        assertThat(list.getQualifier()).isEqualTo("tenantTransactionManager");
        assertThat(list.isReadOnly()).as("o readOnly passa pelo @AliasFor").isTrue();
        assertThat(get.getQualifier()).isEqualTo("tenantTransactionManager");
        assertThat(get.isReadOnly()).isTrue();
    }

    private TransactionAttribute attributeOf(String method, Class<?>... parameters) throws Exception {
        TransactionAttribute attribute = source.getTransactionAttribute(
                UnitService.class.getMethod(method, parameters), UnitService.class);
        assertThat(attribute).as("%s precisa de transação", method).isNotNull();
        return attribute;
    }
}
