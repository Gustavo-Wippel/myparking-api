package com.myparking.api.tenant.stay;

import com.myparking.api.shared.error.ApiException;
import com.myparking.api.shared.error.ConflictException;
import com.myparking.api.tenant.pricing.PriceRates;
import com.myparking.api.tenant.pricing.PriceTableVersion;
import com.myparking.api.tenant.pricing.PriceTableVersionRepository;
import com.myparking.api.tenant.stay.dto.CheckInRequest;
import com.myparking.api.tenant.unit.Unit;
import com.myparking.api.tenant.unit.UnitNotFoundException;
import com.myparking.api.tenant.unit.OperatorUnitRepository;
import com.myparking.api.tenant.unit.UnitRepository;
import com.myparking.api.tenant.unit.UnitScope;
import com.myparking.api.vehicle.VehicleCatalog;
import com.myparking.api.vehicle.VehicleType;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;

import java.math.BigDecimal;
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

class StayServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-10T14:00:05Z");
    private static final PriceRates RATES =
            new PriceRates(15, new BigDecimal("10"), 15, new BigDecimal("3"), new BigDecimal("50"));

    private final UnitRepository units = mock(UnitRepository.class);
    private final PriceTableVersionRepository priceTables = mock(PriceTableVersionRepository.class);
    private final StayRepository stays = mock(StayRepository.class);
    private final VehicleCatalog catalog = mock(VehicleCatalog.class);
    private final StayService service =
            new StayService(units, priceTables, stays, catalog, Clock.fixed(NOW, ZoneOffset.UTC),
                    new UnitScope(mock(OperatorUnitRepository.class))); // sem Sessão: sem restrição

    private final Unit centro = new Unit("Centro", "Rua XV, 100", "Joinville", "SC", NOW);
    private final PriceTableVersion table = new PriceTableVersion(centro, RATES, RATES, NOW.minusSeconds(60));

    @Test
    void checkInCopiesTheCatalogNamesDerivesTheTypeAndFreezesTheCurrentTable() {
        givenUnitWithTable();
        when(catalog.find("fiat", "argo")).thenReturn(Optional.of(
                new VehicleCatalog.Entry("Fiat", "Argo", VehicleType.CAR)));
        when(stays.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        Stay stay = service.checkIn(1L, new CheckInRequest("abc-1234", "fiat", "argo"));

        assertThat(stay.getLicensePlate()).isEqualTo(new LicensePlate("ABC1234"));
        assertThat(stay.getBrand()).isEqualTo("Fiat");
        assertThat(stay.getModel()).isEqualTo("Argo");
        assertThat(stay.getVehicleType()).isEqualTo(VehicleType.CAR);
        assertThat(stay.getPriceTableVersion()).isSameAs(table);
        assertThat(stay.getUnit()).isSameAs(centro);
        assertThat(stay.getCheckInAt()).isEqualTo(NOW);
        assertThat(stay.isOpen()).isTrue();
    }

    @Test
    void aVehicleOutsideTheCatalogIs400() {
        givenUnitWithTable();
        when(catalog.find("Fiat", "Fusca")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.checkIn(1L, new CheckInRequest("ABC1234", "Fiat", "Fusca")))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo("VEHICLE_NOT_IN_CATALOG"));
        verify(stays, never()).saveAndFlush(any());
    }

    @Test
    void aUnitWithoutPriceTableRefusesTheCheckIn() {
        when(units.findById(1L)).thenReturn(Optional.of(centro));
        givenArgo();
        when(priceTables.findFirstByUnit_IdOrderByValidFromDescIdDesc(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.checkIn(1L, new CheckInRequest("ABC1234", "Fiat", "Argo")))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("PRICE_TABLE_REQUIRED"));
        verify(stays, never()).saveAndFlush(any());
    }

    @Test
    void aPlateWithAnOpenStayInTheUnitIs409WithoutThePlateInTheMessage() {
        givenUnitWithTable();
        givenArgo();
        when(stays.existsByUnit_IdAndLicensePlateAndCheckOutAtIsNull(1L, new LicensePlate("ABC1234")))
                .thenReturn(true);

        assertThatThrownBy(() -> service.checkIn(1L, new CheckInRequest("abc-1234", "Fiat", "Argo")))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("STAY_ALREADY_OPEN"))
                .message().doesNotContain("ABC1234").doesNotContain("abc-1234"); // D27: vai para o log
        verify(stays, never()).saveAndFlush(any());
    }

    @Test
    void whenTheIndexStopsARaceTheAnswerIsTheSame409() {
        givenUnitWithTable();
        givenArgo();
        when(stays.saveAndFlush(any())).thenThrow(violationOf("ux_stay_open_plate"));

        assertThatThrownBy(() -> service.checkIn(1L, new CheckInRequest("ABC1234", "Fiat", "Argo")))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("STAY_ALREADY_OPEN"))
                .hasCauseInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void anyOtherViolationIsABugAndIsNotDisguisedAsDuplicate() {
        givenUnitWithTable();
        givenArgo();
        DataIntegrityViolationException other = violationOf("ck_stay_amount");
        when(stays.saveAndFlush(any())).thenThrow(other);

        assertThatThrownBy(() -> service.checkIn(1L, new CheckInRequest("ABC1234", "Fiat", "Argo")))
                .isSameAs(other);
    }

    @Test
    void checkInOnAMissingUnitIs404() {
        when(units.findById(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.checkIn(7L, new CheckInRequest("ABC1234", "Fiat", "Argo")))
                .isInstanceOf(UnitNotFoundException.class);
    }

    @Test
    void listOfAMissingUnitIs404AndAMissingStayToo() {
        when(units.existsById(7L)).thenReturn(false);
        when(stays.findById(9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.listOpen(7L)).isInstanceOf(UnitNotFoundException.class);
        assertThatThrownBy(() -> service.get(9L))
                .isInstanceOfSatisfying(StayNotFoundException.class,
                        e -> assertThat(e.getCode()).isEqualTo("STAY_NOT_FOUND"));
    }

    @Test
    void checkOutClosesTheStayWithTheTimeOfTheClock() {
        Stay stay = new Stay(centro, table, new LicensePlate("ABC1234"), "Fiat", "Argo", VehicleType.CAR,
                NOW.minusSeconds(3600));
        when(stays.findByIdForCheckout(5L)).thenReturn(Optional.of(stay));

        Stay closed = service.checkOut(5L);

        assertThat(closed.getCheckOutAt()).isEqualTo(NOW);
        assertThat(closed.getAmount()).isEqualTo("10.00");
    }

    @Test
    void aLockHeldForTooLongIsStayBusy() {
        when(stays.findByIdForCheckout(5L)).thenThrow(new PessimisticLockingFailureException("55P03"));

        assertThatThrownBy(() -> service.checkOut(5L))
                .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.getCode()).isEqualTo("STAY_BUSY"))
                .hasCauseInstanceOf(PessimisticLockingFailureException.class);
    }

    @Test
    void checkOutOfAMissingStayIs404() {
        when(stays.findByIdForCheckout(9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.checkOut(9L)).isInstanceOf(StayNotFoundException.class);
    }

    /** O que o Spring entrega quando o Postgres recusa com 23505: a do Hibernate, embrulhada. */
    private static DataIntegrityViolationException violationOf(String constraint) {
        return new DataIntegrityViolationException("could not execute statement",
                new ConstraintViolationException("duplicate key", new SQLException("23505"), constraint));
    }

    private void givenUnitWithTable() {
        when(units.findById(1L)).thenReturn(Optional.of(centro));
        when(priceTables.findFirstByUnit_IdOrderByValidFromDescIdDesc(1L)).thenReturn(Optional.of(table));
    }

    private void givenArgo() {
        when(catalog.find("Fiat", "Argo")).thenReturn(Optional.of(
                new VehicleCatalog.Entry("Fiat", "Argo", VehicleType.CAR)));
    }
}
