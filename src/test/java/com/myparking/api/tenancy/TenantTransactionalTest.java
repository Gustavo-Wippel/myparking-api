package com.myparking.api.tenancy;

import com.myparking.api.tenant.pricing.PriceTableService;
import com.myparking.api.tenant.pricing.dto.PriceTableRequest;
import com.myparking.api.tenant.stay.StayService;
import com.myparking.api.tenant.stay.dto.CheckInRequest;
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

        TransactionAttribute replaceTable = attributeOf(PriceTableService.class, "replace", long.class,
                PriceTableRequest.class);
        TransactionAttribute currentTable = attributeOf(PriceTableService.class, "current", long.class);
        assertThat(replaceTable.getQualifier()).isEqualTo("tenantTransactionManager");
        assertThat(replaceTable.isReadOnly()).isFalse();
        assertThat(currentTable.getQualifier()).isEqualTo("tenantTransactionManager");
        assertThat(currentTable.isReadOnly()).isTrue();

        TransactionAttribute checkIn = attributeOf(StayService.class, "checkIn", long.class, CheckInRequest.class);
        TransactionAttribute listOpen = attributeOf(StayService.class, "listOpen", long.class);
        TransactionAttribute getStay = attributeOf(StayService.class, "get", long.class);
        assertThat(checkIn.getQualifier()).isEqualTo("tenantTransactionManager");
        assertThat(checkIn.isReadOnly()).isFalse();
        assertThat(listOpen.getQualifier()).isEqualTo("tenantTransactionManager");
        assertThat(listOpen.isReadOnly()).isTrue();
        assertThat(getStay.getQualifier()).isEqualTo("tenantTransactionManager");
        assertThat(getStay.isReadOnly()).isTrue();
        TransactionAttribute checkOut = attributeOf(StayService.class, "checkOut", long.class);
        assertThat(checkOut.getQualifier()).isEqualTo("tenantTransactionManager");
        assertThat(checkOut.isReadOnly()).isFalse();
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
        return attributeOf(UnitService.class, method, parameters);
    }

    private TransactionAttribute attributeOf(Class<?> service, String method, Class<?>... parameters)
            throws Exception {
        TransactionAttribute attribute = source.getTransactionAttribute(
                service.getMethod(method, parameters), service);
        assertThat(attribute).as("%s precisa de transação", method).isNotNull();
        return attribute;
    }
}
