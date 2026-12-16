package com.myparking.api.tenant.unit;

import com.myparking.api.shared.error.ConflictException;
import com.myparking.api.vehicle.VehicleType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** As regras da Capacidade e da Ocupação (análise 005, RN-01 a RN-06; plano 005, T3.1). */
class UnitCapacityTest {

    private static final boolean REFUSE = false;
    private static final boolean ALLOW = true;

    @Test
    void aNewUnitStartsWithNoOccupiedSpot() {
        UnitCapacity cars = new UnitCapacity(1L, VehicleType.CAR, 40);

        assertThat(cars.occupancy()).isZero();
        assertThat(cars.available()).isEqualTo(40);
        assertThat(cars.isFull()).isFalse();
    }

    @Test
    void aFullUnitRefusesTheCheckInWhenThePolicyRefuses() {
        UnitCapacity cars = occupied(VehicleType.CAR, 2, 2);

        assertThatThrownBy(() -> cars.occupy(REFUSE))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("UNIT_FULL"))
                .hasMessage("A Unidade está lotada para carros: 2 de 2 Vagas ocupadas.");
        assertThat(cars.occupancy()).isEqualTo(2);
    }

    @Test
    void aFullUnitAcceptsTheCheckInWhenThePolicyAllows() {
        UnitCapacity cars = occupied(VehicleType.CAR, 2, 2);

        cars.occupy(ALLOW);

        assertThat(cars.occupancy()).isEqualTo(3);
        assertThat(cars.available()).as("nunca negativo").isZero();
    }

    /** Capacidade 0: o tipo não é atendido na Unidade (ex.: um pátio sem motos). */
    @Test
    void aZeroCapacityIsAlwaysFull() {
        UnitCapacity motorcycles = new UnitCapacity(1L, VehicleType.MOTORCYCLE, 0);

        assertThatThrownBy(() -> motorcycles.occupy(REFUSE))
                .hasMessage("A Unidade está lotada para motos: 0 de 0 Vagas ocupadas.");
    }

    @Test
    void theReleaseFreesOneSpotAndNeverGoesBelowZero() {
        UnitCapacity cars = occupied(VehicleType.CAR, 5, 1);

        cars.release();
        cars.release();

        assertThat(cars.occupancy()).isZero();
        assertThat(cars.available()).isEqualTo(5);
    }

    @Test
    void theCapacityCannotGoBelowTheOccupancy() {
        UnitCapacity cars = occupied(VehicleType.CAR, 10, 7);

        assertThatThrownBy(() -> cars.changeCapacity(6))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("CAPACITY_BELOW_OCCUPANCY"))
                .hasMessage("A Capacidade para carros não pode ser 6: há 7 Vagas ocupadas.");
        assertThat(cars.capacity()).isEqualTo(10);
    }

    @Test
    void theCapacityCanGoDownToTheOccupancy() {
        UnitCapacity cars = occupied(VehicleType.CAR, 10, 7);

        cars.changeCapacity(7);

        assertThat(cars.capacity()).isEqualTo(7);
        assertThat(cars.isFull()).isTrue();
    }

    /** A edição manda a Unidade inteira: a mesma Capacidade passa sem validar, mesmo acima da Ocupação. */
    @Test
    void theSameCapacityPassesEvenWithTheUnitAboveIt() {
        UnitCapacity cars = occupied(VehicleType.CAR, 2, 2);
        cars.occupy(ALLOW); // 3 de 2: a Política permitia

        cars.changeCapacity(2);

        assertThat(cars.capacity()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 10_000})
    void aCapacityOutOfRangeIsAProgrammingError(int capacity) {
        assertThatThrownBy(() -> new UnitCapacity(1L, VehicleType.CAR, capacity))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static UnitCapacity occupied(VehicleType type, int capacity, int occupancy) {
        UnitCapacity row = new UnitCapacity(1L, type, capacity);
        for (int i = 0; i < occupancy; i++) {
            row.occupy(REFUSE);
        }
        return row;
    }
}
