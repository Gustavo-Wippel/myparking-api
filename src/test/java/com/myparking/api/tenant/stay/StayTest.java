package com.myparking.api.tenant.stay;

import com.myparking.api.tenant.pricing.PriceRates;
import com.myparking.api.tenant.pricing.PriceTableVersion;
import com.myparking.api.tenant.unit.Unit;
import com.myparking.api.tenant.user.TenantRole;
import com.myparking.api.tenant.user.TenantUser;
import com.myparking.api.vehicle.VehicleType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** O Checkout no domínio, sem banco: o valor, a Estadia já encerrada e o relógio atrás. */
class StayTest {

    private static final Instant CHECK_IN = Instant.parse("2026-12-10T10:00:00Z");
    private static final TenantUser BY = new TenantUser(UUID.randomUUID(), "Otto Operador", "otto@empresa.test",
            TenantRole.OPERATOR, CHECK_IN);

    private final Unit centro = new Unit("Centro", "Rua XV, 100", "Joinville", "SC", CHECK_IN);
    private final PriceTableVersion table = new PriceTableVersion(centro,
            rates("10.00", "3.00", "50.00"), rates("5.00", "1.50", "25.00"), CHECK_IN.minusSeconds(60));

    @Test
    void checkOutChargesTheRatesOfTheVehicleType() {
        Stay car = stay(VehicleType.CAR);
        Stay moto = stay(VehicleType.MOTORCYCLE);

        car.checkOut(CHECK_IN.plus(Duration.ofMinutes(140)), BY);  // 2h20: 10 + 6 × 3
        moto.checkOut(CHECK_IN.plus(Duration.ofMinutes(140)), BY); // 2h20: 5 + 6 × 1,50

        assertThat(car.getAmount()).isEqualTo("28.00");
        assertThat(moto.getAmount()).isEqualTo("14.00");
        assertThat(car.getCheckOutAt()).isEqualTo(CHECK_IN.plus(Duration.ofMinutes(140)));
        assertThat(car.isOpen()).isFalse();
    }

    @Test
    void aClosedStayCannotBeCheckedOutAgainAndKeepsItsValues() {
        Stay car = stay(VehicleType.CAR);
        car.checkOut(CHECK_IN.plus(Duration.ofHours(1)), BY);

        assertThatThrownBy(() -> car.checkOut(CHECK_IN.plus(Duration.ofHours(5)), BY))
                .isInstanceOfSatisfying(StayAlreadyClosedException.class,
                        e -> assertThat(e.getCode()).isEqualTo("STAY_ALREADY_CLOSED"));
        assertThat(car.getAmount()).isEqualTo("10.00");
        assertThat(car.getCheckOutAt()).isEqualTo(CHECK_IN.plus(Duration.ofHours(1)));
    }

    /** RN-18: o relógio deste servidor está 2 s atrás do relógio de quem fez o Check-in. */
    @Test
    void aCheckOutBeforeTheCheckInBecomesZeroDuration() {
        Stay car = stay(VehicleType.CAR);

        car.checkOut(CHECK_IN.minusSeconds(2), BY);

        assertThat(car.getCheckOutAt()).isEqualTo(CHECK_IN);
        assertThat(car.getAmount()).isEqualTo("0.00");
    }

    private Stay stay(VehicleType type) {
        return new Stay(centro, table, new LicensePlate("ABC1234"), "Fiat", "Argo", type, CHECK_IN, BY);
    }

    private static PriceRates rates(String firstHour, String fraction, String cap) {
        return new PriceRates(15, new BigDecimal(firstHour), 15, new BigDecimal(fraction), new BigDecimal(cap));
    }
}
