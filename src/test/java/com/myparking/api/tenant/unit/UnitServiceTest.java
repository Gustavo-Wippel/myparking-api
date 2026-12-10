package com.myparking.api.tenant.unit;

import com.myparking.api.shared.error.ConflictException;
import com.myparking.api.tenant.unit.dto.CreateUnitRequest;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * As regras do cadastro de Unidade, sem banco. O índice {@code ux_unit_name} de verdade é provado
 * no {@code UnitIT}; aqui se prova o que o service faz quando o banco o denuncia.
 */
class UnitServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-10T13:45:30Z");

    private final UnitRepository repository = mock(UnitRepository.class);
    private final UnitService service = new UnitService(repository, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void createsWithTheNameTrimmedTheStateInUpperCaseAndTheTimeOfTheClock() {
        when(repository.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        Unit unit = service.create(new CreateUnitRequest("  Centro ", " Rua XV, 100 ", "Joinville", "sc"));

        assertThat(unit.getName()).isEqualTo("Centro");
        assertThat(unit.getAddress()).isEqualTo("Rua XV, 100");
        assertThat(unit.getState()).isEqualTo("SC");
        assertThat(unit.getCreatedAt()).isEqualTo(NOW);
        assertThat(unit.getUpdatedAt()).isEqualTo(NOW);
        verify(repository).existsByNameIgnoringCase("Centro"); // já sem os espaços
    }

    @Test
    void aDuplicateNameIsRefusedBeforeTheInsert() {
        when(repository.existsByNameIgnoringCase("centro")).thenReturn(true);

        assertThatThrownBy(() -> service.create(new CreateUnitRequest("centro", "Rua XV, 100", "Joinville", "SC")))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("UNIT_ALREADY_EXISTS"))
                .hasMessage("Já existe uma Unidade chamada \"centro\" nesta Empresa.");
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void whenTheIndexStopsARaceTheAnswerIsTheSame409() {
        when(repository.saveAndFlush(any())).thenThrow(violationOf("ux_unit_name"));

        assertThatThrownBy(() -> service.create(new CreateUnitRequest("Centro", "Rua XV, 100", "Joinville", "SC")))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("UNIT_ALREADY_EXISTS"))
                .hasCauseInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void anyOtherViolationIsABugAndIsNotDisguisedAsDuplicate() {
        DataIntegrityViolationException other = violationOf("ck_unit_state");
        when(repository.saveAndFlush(any())).thenThrow(other);

        assertThatThrownBy(() -> service.create(new CreateUnitRequest("Centro", "Rua XV, 100", "Joinville", "SC")))
                .isSameAs(other);
    }

    @Test
    void aMissingUnitIs404() {
        when(repository.findById(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(7L))
                .isInstanceOfSatisfying(UnitNotFoundException.class,
                        e -> assertThat(e.getCode()).isEqualTo("UNIT_NOT_FOUND"));
    }

    /** O que o Spring entrega quando o Postgres recusa com 23505: a do Hibernate, embrulhada. */
    private static DataIntegrityViolationException violationOf(String constraint) {
        return new DataIntegrityViolationException("could not execute statement",
                new ConstraintViolationException("duplicate key", new SQLException("23505"), constraint));
    }
}
