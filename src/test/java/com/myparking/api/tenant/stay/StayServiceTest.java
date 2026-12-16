package com.myparking.api.tenant.stay;

import com.myparking.api.shared.error.ApiException;
import com.myparking.api.shared.error.ConflictException;
import com.myparking.api.tenant.pricing.PriceRates;
import com.myparking.api.tenant.pricing.PriceTableVersion;
import com.myparking.api.tenant.pricing.PriceTableVersionRepository;
import com.myparking.api.tenant.stay.dto.CheckInRequest;
import com.myparking.api.tenant.unit.Unit;
import com.myparking.api.tenant.unit.UnitCapacity;
import com.myparking.api.tenant.unit.UnitCapacityRepository;
import com.myparking.api.tenant.unit.UnitNotFoundException;
import com.myparking.api.tenant.unit.OperatorUnitRepository;
import com.myparking.api.tenant.unit.UnitRepository;
import com.myparking.api.tenant.unit.UnitScope;
import com.myparking.api.tenant.user.TenantRole;
import com.myparking.api.tenant.user.TenantUser;
import com.myparking.api.tenant.user.TenantUserRepository;
import com.myparking.api.vehicle.VehicleCatalog;
import com.myparking.api.vehicle.VehicleType;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StayServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-10T14:00:05Z");
    private static final UUID MANAGER_ID = UUID.randomUUID();
    private static final UUID COLLEAGUE_ID = UUID.randomUUID();
    private static final PriceRates RATES =
            new PriceRates(15, new BigDecimal("10"), 15, new BigDecimal("3"), new BigDecimal("50"));

    private final UnitRepository units = mock(UnitRepository.class);
    private final PriceTableVersionRepository priceTables = mock(PriceTableVersionRepository.class);
    private final StayRepository stays = mock(StayRepository.class);
    private final VehicleCatalog catalog = mock(VehicleCatalog.class);
    private final TenantUserRepository tenantUsers = mock(TenantUserRepository.class);
    private final UnitCapacityRepository capacities = mock(UnitCapacityRepository.class);
    private final StayService service =
            new StayService(units, priceTables, stays, catalog, Clock.fixed(NOW, ZoneOffset.UTC),
                    new UnitScope(mock(OperatorUnitRepository.class)), tenantUsers, capacities);
    /** As Vagas de carro do Centro: 10, nenhuma ocupada. */
    private final UnitCapacity centroCars = new UnitCapacity(1L, VehicleType.CAR, 10);

    private final Unit centro = new Unit("Centro", "Rua XV, 100", "Joinville", "SC", NOW);
    private final PriceTableVersion table = new PriceTableVersion(centro, RATES, RATES, NOW.minusSeconds(60));
    private final TenantUser manager = new TenantUser(MANAGER_ID, "Gina Gestora", "gina@empresa.test", TenantRole.MANAGER, NOW);
    private final TenantUser colleague = new TenantUser(COLLEAGUE_ID, "Olga Gestora", "olga@empresa.test", TenantRole.MANAGER, NOW);

    /** Quem está na Sessão: o Check-in e o Checkout gravam o cadastro dele (RN-17). */
    private void signIn(TenantUser user) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "HS256").subject(user.getId().toString())
                .issuedAt(NOW).expiresAt(NOW.plusSeconds(60)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()))));
        when(tenantUsers.findById(user.getId())).thenReturn(Optional.of(user));
    }

    @BeforeEach
    void managerSignedIn() {
        signIn(manager);
        ReflectionTestUtils.setField(centro, "id", 1L); // o id que o banco daria
        when(capacities.findForUpdate(1L, VehicleType.CAR)).thenReturn(Optional.of(centroCars));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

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
        assertThat(stay.getCheckInBy()).as("quem está na Sessão (RN-17)").isSameAs(manager);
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

    // A Capacidade (plano 005, T3.3).

    @Test
    void theCheckInOccupiesASpotOfTheVehicleType() {
        givenUnitWithTable();
        givenArgo();
        when(stays.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        service.checkIn(1L, new CheckInRequest("ABC1234", "Fiat", "Argo"));

        assertThat(centroCars.occupancy()).isEqualTo(1);
    }

    @Test
    void aFullUnitRefusesTheCheckInAndSavesNothing() {
        givenUnitWithTable();
        givenArgo();
        fill(centroCars);

        assertThatThrownBy(() -> service.checkIn(1L, new CheckInRequest("ABC1234", "Fiat", "Argo")))
                .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.getCode()).isEqualTo("UNIT_FULL"));
        verify(stays, never()).saveAndFlush(any());
    }

    /** A Política é lida DEPOIS da trava, numa consulta própria, e não da Unidade carregada no começo. */
    @Test
    void aFullUnitAcceptsTheCheckInWhenThePolicyAllows() {
        givenUnitWithTable();
        givenArgo();
        fill(centroCars);
        when(units.isOverCapacityAllowed(1L)).thenReturn(true);
        when(stays.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        service.checkIn(1L, new CheckInRequest("ABC1234", "Fiat", "Argo"));

        assertThat(centroCars.occupancy()).isEqualTo(11);
    }

    /** RN-04: a lotação é a última checagem; a placa em aberto responde antes, sem nem travar a linha. */
    @Test
    void aPlateAlreadyOpenIsReportedEvenWithTheUnitFull() {
        givenUnitWithTable();
        givenArgo();
        fill(centroCars);
        when(stays.existsByUnit_IdAndLicensePlateAndCheckOutAtIsNull(1L, new LicensePlate("ABC1234"))).thenReturn(true);

        assertThatThrownBy(() -> service.checkIn(1L, new CheckInRequest("ABC1234", "Fiat", "Argo")))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("STAY_ALREADY_OPEN"));
        verify(capacities, never()).findForUpdate(1L, VehicleType.CAR);
    }

    @Test
    void aCapacityLockHeldForTooLongIsUnitBusy() {
        givenUnitWithTable();
        givenArgo();
        when(capacities.findForUpdate(1L, VehicleType.CAR)).thenThrow(new PessimisticLockingFailureException("55P03"));

        assertThatThrownBy(() -> service.checkIn(1L, new CheckInRequest("ABC1234", "Fiat", "Argo")))
                .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.getCode()).isEqualTo("UNIT_BUSY"))
                .hasCauseInstanceOf(PessimisticLockingFailureException.class);
    }

    @Test
    void theCheckOutReleasesTheSpot() {
        centroCars.occupy(false);
        Stay stay = new Stay(centro, table, new LicensePlate("ABC1234"), "Fiat", "Argo", VehicleType.CAR,
                NOW.minusSeconds(3600), manager);
        when(stays.findByIdForCheckout(5L)).thenReturn(Optional.of(stay));

        service.checkOut(5L);

        assertThat(centroCars.occupancy()).isZero();
    }

    /** Uma Estadia já encerrada não libera Vaga de novo: o domínio recusa antes da trava do contador. */
    @Test
    void aSecondCheckOutDoesNotReleaseTwice() {
        centroCars.occupy(false);
        Stay stay = new Stay(centro, table, new LicensePlate("ABC1234"), "Fiat", "Argo", VehicleType.CAR,
                NOW.minusSeconds(3600), manager);
        when(stays.findByIdForCheckout(5L)).thenReturn(Optional.of(stay));
        service.checkOut(5L);
        centroCars.occupy(false); // outro carro entrou

        assertThatThrownBy(() -> service.checkOut(5L))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("STAY_ALREADY_CLOSED"));
        assertThat(centroCars.occupancy()).isEqualTo(1);
    }

    private static void fill(UnitCapacity capacity) {
        while (!capacity.isFull()) {
            capacity.occupy(false);
        }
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
        when(stays.findWithPeopleById(9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.listOpen(7L)).isInstanceOf(UnitNotFoundException.class);
        assertThatThrownBy(() -> service.get(9L))
                .isInstanceOfSatisfying(StayNotFoundException.class,
                        e -> assertThat(e.getCode()).isEqualTo("STAY_NOT_FOUND"));
    }

    @Test
    void checkOutClosesTheStayWithTheTimeOfTheClock() {
        Stay stay = new Stay(centro, table, new LicensePlate("ABC1234"), "Fiat", "Argo", VehicleType.CAR,
                NOW.minusSeconds(3600), manager);
        when(stays.findByIdForCheckout(5L)).thenReturn(Optional.of(stay));
        signIn(colleague);

        Stay closed = service.checkOut(5L);

        assertThat(closed.getCheckOutAt()).isEqualTo(NOW);
        assertThat(closed.getAmount()).isEqualTo("10.00");
        assertThat(closed.getCheckInBy()).isSameAs(manager);
        assertThat(closed.getCheckOutBy()).as("quem fez o Checkout, não o Check-in").isSameAs(colleague);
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
