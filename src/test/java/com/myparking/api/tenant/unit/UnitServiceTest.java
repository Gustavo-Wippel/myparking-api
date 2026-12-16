package com.myparking.api.tenant.unit;

import com.myparking.api.shared.error.ConflictException;
import com.myparking.api.tenant.unit.dto.CapacityRequest;
import com.myparking.api.tenant.unit.dto.UnitOccupancyResponse;
import com.myparking.api.tenant.unit.dto.UnitRequest;
import com.myparking.api.vehicle.VehicleType;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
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
    private final UnitCapacityRepository capacities = mock(UnitCapacityRepository.class);
    private final UnitService service = new UnitService(repository, Clock.fixed(NOW, ZoneOffset.UTC),
            new UnitScope(mock(OperatorUnitRepository.class)), capacities); // sem Sessão: sem restrição

    @Test
    void createsWithTheNameTrimmedTheStateInUpperCaseAndTheTimeOfTheClock() {
        when(repository.saveAndFlush(any())).thenAnswer(UnitServiceTest::withId);

        Unit unit = service.create(request("  Centro ", " Rua XV, 100 ", "Joinville", "sc")).unit();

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

        assertThatThrownBy(() -> service.create(request("centro", "Rua XV, 100", "Joinville", "SC")))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("UNIT_ALREADY_EXISTS"))
                .hasMessage("Já existe uma Unidade chamada \"centro\" nesta Empresa.");
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void whenTheIndexStopsARaceTheAnswerIsTheSame409() {
        when(repository.saveAndFlush(any())).thenThrow(violationOf("ux_unit_name"));

        assertThatThrownBy(() -> service.create(request("Centro", "Rua XV, 100", "Joinville", "SC")))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("UNIT_ALREADY_EXISTS"))
                .hasCauseInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void anyOtherViolationIsABugAndIsNotDisguisedAsDuplicate() {
        DataIntegrityViolationException other = violationOf("ck_unit_state");
        when(repository.saveAndFlush(any())).thenThrow(other);

        assertThatThrownBy(() -> service.create(request("Centro", "Rua XV, 100", "Joinville", "SC")))
                .isSameAs(other);
    }

    @Test
    void aMissingUnitIs404() {
        when(repository.findById(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(7L))
                .isInstanceOfSatisfying(UnitNotFoundException.class,
                        e -> assertThat(e.getCode()).isEqualTo("UNIT_NOT_FOUND"));
    }

    @Test
    void editReplacesNameAndAddressNormalizedWithTheTimeOfTheClock() {
        Unit centro = new Unit("Centro", "Rua XV, 100", "Joinville", "SC", NOW.minusSeconds(3600));
        givenCapacities(1L, 0);
        when(repository.findById(1L)).thenReturn(Optional.of(centro));
        when(repository.saveAndFlush(centro)).thenReturn(centro);

        Unit edited = service.update(1L, request(" Centro Histórico ", "Rua XV, 200", "Joinville", "sc")).unit();

        assertThat(edited.getName()).isEqualTo("Centro Histórico");
        assertThat(edited.getAddress()).isEqualTo("Rua XV, 200");
        assertThat(edited.getState()).isEqualTo("SC");
        assertThat(edited.getCreatedAt()).as("a criação não muda").isEqualTo(NOW.minusSeconds(3600));
        assertThat(edited.getUpdatedAt()).isEqualTo(NOW);
        verify(repository).existsByNameIgnoringCaseInAnotherUnit("Centro Histórico", 1L);
    }

    @Test
    void editToTheNameOfAnotherUnitIs409AndChangesNothing() {
        Unit centro = new Unit("Centro", "Rua XV, 100", "Joinville", "SC", NOW);
        when(repository.findById(1L)).thenReturn(Optional.of(centro));
        when(repository.existsByNameIgnoringCaseInAnotherUnit("Norte", 1L)).thenReturn(true);

        assertThatThrownBy(() -> service.update(1L, request("Norte", "Rua 2", "Joinville", "SC")))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("UNIT_ALREADY_EXISTS"));
        assertThat(centro.getName()).isEqualTo("Centro");
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void editRaceStoppedByTheIndexIsTheSame409() {
        Unit centro = new Unit("Centro", "Rua XV, 100", "Joinville", "SC", NOW);
        givenCapacities(1L, 0);
        when(repository.findById(1L)).thenReturn(Optional.of(centro));
        when(repository.saveAndFlush(centro)).thenThrow(violationOf("ux_unit_name"));

        assertThatThrownBy(() -> service.update(1L, request("Norte", "Rua 2", "Joinville", "SC")))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("UNIT_ALREADY_EXISTS"));
    }

    @Test
    void editOfAMissingUnitIs404() {
        when(repository.findById(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(7L, request("Norte", "Rua 2", "Joinville", "SC")))
                .isInstanceOf(UnitNotFoundException.class);
    }

    // A Capacidade e a Política (plano 005, T3.2).

    @Test
    void theCreationSavesBothCapacityRowsAndThePolicy() {
        when(repository.saveAndFlush(any())).thenAnswer(UnitServiceTest::withId);

        UnitWithCapacity created = service.create(new UnitRequest("Centro", "Rua XV, 100", "Joinville", "SC",
                new CapacityRequest(40, 0), true));

        assertThat(created.carCapacity()).isEqualTo(40);
        assertThat(created.motorcycleCapacity()).as("zero: a Unidade não recebe motos").isZero();
        assertThat(created.unit().isOverCapacityAllowed()).isTrue();
        verify(capacities).saveAll(argThat((List<UnitCapacity> rows) -> rows.size() == 2
                && rows.stream().allMatch(row -> row.unitId() == 1L && row.occupancy() == 0)));
    }

    @Test
    void withoutThePolicyTheDefaultIsToRefuse() {
        when(repository.saveAndFlush(any())).thenAnswer(UnitServiceTest::withId);

        UnitWithCapacity created = service.create(request("Centro", "Rua XV, 100", "Joinville", "SC"));

        assertThat(created.unit().isOverCapacityAllowed()).isFalse();
    }

    @Test
    void theEditLocksTheRowsAndRefusesACapacityBelowTheOccupancy() {
        Unit centro = new Unit("Centro", "Rua XV, 100", "Joinville", "SC", NOW);
        when(repository.findById(1L)).thenReturn(Optional.of(centro));
        givenCapacities(1L, 7); // 7 carros no pátio

        assertThatThrownBy(() -> service.update(1L, new UnitRequest("Centro", "Rua XV, 100", "Joinville", "SC",
                new CapacityRequest(6, 10), false)))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("CAPACITY_BELOW_OCCUPANCY"));
        verify(capacities).findAllForUpdate(1L);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void theEditChangesCapacityAndPolicy() {
        Unit centro = new Unit("Centro", "Rua XV, 100", "Joinville", "SC", NOW);
        when(repository.findById(1L)).thenReturn(Optional.of(centro));
        when(repository.saveAndFlush(centro)).thenReturn(centro);
        List<UnitCapacity> rows = givenCapacities(1L, 7);

        UnitWithCapacity edited = service.update(1L, new UnitRequest("Centro", "Rua XV, 100", "Joinville", "SC",
                new CapacityRequest(7, 25), true));

        assertThat(edited.carCapacity()).isEqualTo(7);
        assertThat(rows).extracting(UnitCapacity::capacity).containsExactly(7, 25);
        assertThat(centro.isOverCapacityAllowed()).isTrue();
    }

    /** A lista busca as Capacidades de todas as Unidades numa consulta só, e não uma por Unidade. */
    @Test
    void theListReadsTheCapacitiesOfAllUnitsInOneQuery() {
        Unit centro = withId(new Unit("Centro", "Rua XV, 100", "Joinville", "SC", NOW), 1L);
        Unit norte = withId(new Unit("Norte", "Rua 2", "Joinville", "SC", NOW), 2L);
        when(repository.findAllByOrderByNameAsc()).thenReturn(List.of(centro, norte));
        when(capacities.findAllByUnitIds(List.of(1L, 2L))).thenReturn(List.of(
                new UnitCapacity(1L, VehicleType.CAR, 40), new UnitCapacity(1L, VehicleType.MOTORCYCLE, 10),
                new UnitCapacity(2L, VehicleType.CAR, 5), new UnitCapacity(2L, VehicleType.MOTORCYCLE, 0)));

        List<UnitWithCapacity> list = service.list();

        assertThat(list).extracting(UnitWithCapacity::carCapacity).containsExactly(40, 5);
        verify(capacities).findAllByUnitIds(List.of(1L, 2L));
    }

    @Test
    void theOccupancyGroupsTheTwoRowsOfEachUnitAndNeverShowsANegativeAvailability() {
        when(capacities.findAllOccupancy()).thenReturn(List.of(
                new UnitOccupancyRow(1L, "Centro", "Rua XV, 100", true, VehicleType.CAR, 40, 43),
                new UnitOccupancyRow(1L, "Centro", "Rua XV, 100", true, VehicleType.MOTORCYCLE, 10, 2),
                new UnitOccupancyRow(2L, "Norte", "Rua 2", false, VehicleType.CAR, 5, 0),
                new UnitOccupancyRow(2L, "Norte", "Rua 2", false, VehicleType.MOTORCYCLE, 0, 0)));

        List<UnitOccupancyResponse> occupancy = service.occupancy();

        assertThat(occupancy).extracting(UnitOccupancyResponse::name).containsExactly("Centro", "Norte");
        assertThat(occupancy.getFirst().car()).isEqualTo(new UnitOccupancyResponse.Spots(40, 43, 0));
        assertThat(occupancy.getFirst().motorcycle()).isEqualTo(new UnitOccupancyResponse.Spots(10, 2, 8));
        assertThat(occupancy.getFirst().overCapacityAllowed()).isTrue();
    }

    /** As duas linhas travadas da Unidade: carros com {@code carsInside} ocupadas, de 40; motos, 10 livres. */
    private List<UnitCapacity> givenCapacities(long unitId, int carsInside) {
        UnitCapacity cars = new UnitCapacity(unitId, VehicleType.CAR, 40);
        for (int i = 0; i < carsInside; i++) {
            cars.occupy(false);
        }
        List<UnitCapacity> rows = List.of(cars, new UnitCapacity(unitId, VehicleType.MOTORCYCLE, 10));
        when(capacities.findAllForUpdate(unitId)).thenReturn(rows);
        return rows;
    }

    /** Uma Unidade válida com 40 Vagas de carro e 10 de moto, sem a Política (o padrão: recusar). */
    private static UnitRequest request(String name, String address, String city, String state) {
        return new UnitRequest(name, address, city, state, new CapacityRequest(40, 10), null);
    }

    /** O que o saveAndFlush faz de verdade: o banco dá o id (IDENTITY). */
    private static Unit withId(InvocationOnMock call) {
        return withId(call.<Unit>getArgument(0), 1L);
    }

    private static Unit withId(Unit unit, long id) {
        ReflectionTestUtils.setField(unit, "id", id);
        return unit;
    }

    /** O que o Spring entrega quando o Postgres recusa com 23505: a do Hibernate, embrulhada. */
    private static DataIntegrityViolationException violationOf(String constraint) {
        return new DataIntegrityViolationException("could not execute statement",
                new ConstraintViolationException("duplicate key", new SQLException("23505"), constraint));
    }
}
