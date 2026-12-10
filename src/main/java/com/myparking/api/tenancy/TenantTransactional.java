package com.myparking.api.tenancy;

import org.springframework.core.annotation.AliasFor;
import org.springframework.transaction.annotation.Transactional;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Uma transação no banco da EMPRESA da requisição (plano 002, T2.1). Use esta anotação, e nunca um
 * {@code @Transactional} sem nome, em tudo o que vive no pacote {@code tenant}.
 *
 * <p><b>Por quê.</b> A API tem DOIS gerenciadores de transação: o do autenticador
 * ({@code authTransactionManager}, o {@code @Primary}) e o das Empresas
 * ({@code tenantTransactionManager}). Um {@code @Transactional} sem nome usa o {@code @Primary}: a
 * transação seria aberta no AUTENTICADOR, e os comandos no banco da Empresa rodariam fora dela,
 * cada um confirmado sozinho. Nenhum erro avisaria; um rollback simplesmente não desfaria nada.
 *
 * <p><b>Como funciona.</b> É uma meta-anotação: o Spring enxerga o {@code @Transactional} que está
 * nela, com o gerenciador já escolhido. O {@code @AliasFor} repassa o {@code readOnly} para o
 * {@code @Transactional}. Como todo {@code @Transactional}, vale por um proxy em volta do bean:
 * um método chamando outro do mesmo bean não passa pelo proxy e não abre transação nova.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Transactional(transactionManager = "tenantTransactionManager")
public @interface TenantTransactional {

    /** Só leitura: o Hibernate não confere alterações ao fim, e o Postgres sabe que nada será gravado. */
    @AliasFor(annotation = Transactional.class)
    boolean readOnly() default false;
}
