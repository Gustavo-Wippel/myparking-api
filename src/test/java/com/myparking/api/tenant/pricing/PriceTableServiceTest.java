package com.myparking.api.tenant.pricing;

import com.myparking.api.tenant.pricing.dto.PriceRatesRequest;
import com.myparking.api.tenant.pricing.dto.PriceTableRequest;
import com.myparking.api.tenant.unit.Unit;
import com.myparking.api.tenant.unit.UnitNotFoundException;
import com.myparking.api.tenant.unit.OperatorUnitRepository;
import com.myparking.api.tenant.unit.UnitRepository;
import com.myparking.api.tenant.unit.UnitScope;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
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

class PriceTableServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-10T14:00:05Z");
    private static final PriceTableRequest REQUEST = new PriceTableRequest(
            new PriceRatesRequest(15, new BigDecimal("10"), 15, new BigDecimal("3.00"), new BigDecimal("50.00")),
            new PriceRatesRequest(10, new BigDecimal("5.00"), 30, new BigDecimal("2.00"), new BigDecimal("25.00")));

    private final UnitRepository units = mock(UnitRepository.class);
    private final PriceTableVersionRepository versions = mock(PriceTableVersionRepository.class);
    private final PriceTableService service = new PriceTableService(units, versions, Clock.fixed(NOW, ZoneOffset.UTC),
            new UnitScope(mock(OperatorUnitRepository.class))); // sem Sessão: sem restrição

    @Test
    void replaceAddsAVersionValidFromTheClock() {
        Unit centro = new Unit("Centro", "Rua XV, 100", "Joinville", "SC", NOW);
        when(units.findById(1L)).thenReturn(Optional.of(centro));
        when(versions.save(any())).thenAnswer(call -> call.getArgument(0));

        PriceTableVersion version = service.replace(1L, REQUEST);

        assertThat(version.getUnit()).isSameAs(centro);
        assertThat(version.getValidFrom()).isEqualTo(NOW);
        assertThat(version.getCar()).isEqualTo(
                new PriceRates(15, new BigDecimal("10.00"), 15, new BigDecimal("3.00"), new BigDecimal("50.00")));
        assertThat(version.getMotorcycle().fractionMinutes()).isEqualTo(30);
    }

    @Test
    void replaceOnAMissingUnitIs404AndSavesNothing() {
        when(units.findById(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.replace(7L, REQUEST)).isInstanceOf(UnitNotFoundException.class);
        verify(versions, never()).save(any());
    }

    @Test
    void currentOfAMissingUnitIsUnitNotFound() {
        when(units.existsById(7L)).thenReturn(false);

        assertThatThrownBy(() -> service.current(7L)).isInstanceOf(UnitNotFoundException.class);
    }

    @Test
    void currentOfAUnitWithoutTableIsPriceTableNotFound() {
        when(units.existsById(1L)).thenReturn(true);
        when(versions.findFirstByUnit_IdOrderByValidFromDescIdDesc(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.current(1L))
                .isInstanceOfSatisfying(PriceTableNotFoundException.class,
                        e -> assertThat(e.getCode()).isEqualTo("PRICE_TABLE_NOT_FOUND"));
    }
}
