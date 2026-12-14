package com.myparking.api.tenant.stay;

import com.myparking.api.tenant.pricing.PriceTableVersion;
import com.myparking.api.tenant.unit.Unit;
import com.myparking.api.tenant.user.TenantUser;
import com.myparking.api.vehicle.VehicleType;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Uma Estadia (GLOSSARY): o período de um veículo numa Unidade, do Check-in ao Checkout. Enquanto
 * {@code checkOutAt} é nulo, está em aberto. O Checkout (T4.4) preenche a saída e o valor juntos.
 */
@Entity
@Table(name = "stay")
public class Stay {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** LAZY, como na Tabela de preços (decisão 2A da T3.2). */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "unit_id", nullable = false, updatable = false)
    private Unit unit;

    /** A versão vigente no Check-in, que "congela" o preço desta Estadia (RN-09, ADR 0008). */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "price_table_version_id", nullable = false, updatable = false)
    private PriceTableVersion priceTableVersion;

    @Convert(converter = LicensePlateConverter.class)
    @Column(name = "license_plate", nullable = false, updatable = false, length = 7)
    private LicensePlate licensePlate;

    /** Cópia do nome no Catálogo no momento do Check-in (RN-06). */
    @Column(nullable = false, updatable = false, length = 100)
    private String brand;

    @Column(nullable = false, updatable = false, length = 100)
    private String model;

    /** STRING, e não ORDINAL: com ORDINAL, reordenar o enum trocaria carros por motos no banco. */
    @Enumerated(EnumType.STRING)
    @Column(name = "vehicle_type", nullable = false, updatable = false, length = 10)
    private VehicleType vehicleType;

    @Column(name = "check_in_at", nullable = false, updatable = false)
    private Instant checkInAt;

    @Column(name = "check_out_at")
    private Instant checkOutAt;

    @Column(precision = 12, scale = 2)
    private BigDecimal amount;

    /**
     * Quem fez o Check-in (RF-12, RN-17): o cadastro no banco da Empresa. Nulo só nas Estadias de antes da
     * V8; toda Estadia nova o exige. LAZY: a lista e o detalhe o buscam junto, com um {@code @EntityGraph}
     * (sem N+1), e o resto da API não precisa dele.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "check_in_by", updatable = false)
    private TenantUser checkInBy;

    /** Quem fez o Checkout; nulo enquanto a Estadia está em aberto. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "check_out_by")
    private TenantUser checkOutBy;

    /** Para o Hibernate. */
    protected Stay() {
    }

    /**
     * O Check-in. {@code checkInAt} vem do Clock da aplicação: ninguém informa o horário (RN-08).
     * {@code checkInBy} é quem está na Sessão (RN-17).
     */
    public Stay(Unit unit, PriceTableVersion priceTableVersion, LicensePlate licensePlate, String brand,
                String model, VehicleType vehicleType, Instant checkInAt, TenantUser checkInBy) {
        this.checkInBy = Objects.requireNonNull(checkInBy);
        this.unit = Objects.requireNonNull(unit);
        this.priceTableVersion = Objects.requireNonNull(priceTableVersion);
        this.licensePlate = Objects.requireNonNull(licensePlate);
        this.brand = Objects.requireNonNull(brand);
        this.model = Objects.requireNonNull(model);
        this.vehicleType = Objects.requireNonNull(vehicleType);
        this.checkInAt = Objects.requireNonNull(checkInAt);
    }

    public boolean isOpen() {
        return checkOutAt == null;
    }

    /**
     * O Checkout (RF-07): grava a saída e o valor, calculado com a versão da Tabela de preços do
     * Check-in (RN-09) e os valores do tipo do veículo (RN-12).
     *
     * <p>Saída antes da entrada (RN-18, D33): acontece quando o Check-in e o Checkout rodam em
     * servidores com relógios diferentes. A saída é gravada igual à entrada (duração zero), e quem chama
     * registra o WARN.
     *
     * @param by quem está na Sessão (RN-17)
     * @throws StayAlreadyClosedException se a Estadia já teve Checkout (RN-14)
     */
    public void checkOut(Instant now, TenantUser by) {
        Objects.requireNonNull(now);
        Objects.requireNonNull(by);
        if (!isOpen()) {
            throw new StayAlreadyClosedException();
        }
        Instant out = now.isBefore(checkInAt) ? checkInAt : now;
        this.amount = priceTableVersion.ratesFor(vehicleType).priceFor(Duration.between(checkInAt, out));
        this.checkOutAt = out;
        this.checkOutBy = by;
    }

    /** Quem fez o Check-in; nulo nas Estadias de antes da V8. */
    public TenantUser getCheckInBy() {
        return checkInBy;
    }

    public TenantUser getCheckOutBy() {
        return checkOutBy;
    }

    public Long getId() {
        return id;
    }

    public Unit getUnit() {
        return unit;
    }

    public PriceTableVersion getPriceTableVersion() {
        return priceTableVersion;
    }

    public LicensePlate getLicensePlate() {
        return licensePlate;
    }

    public String getBrand() {
        return brand;
    }

    public String getModel() {
        return model;
    }

    public VehicleType getVehicleType() {
        return vehicleType;
    }

    public Instant getCheckInAt() {
        return checkInAt;
    }

    public Instant getCheckOutAt() {
        return checkOutAt;
    }

    public BigDecimal getAmount() {
        return amount;
    }
}
