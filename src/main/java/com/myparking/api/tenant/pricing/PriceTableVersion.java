package com.myparking.api.tenant.pricing;

import com.myparking.api.tenant.unit.Unit;
import com.myparking.api.vehicle.VehicleType;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;

/**
 * Uma versão da Tabela de preços de uma Unidade (ADR 0008): os valores de carro e de moto, vigentes a
 * partir de {@code validFrom}. Não há setters: uma versão gravada nunca muda, e mudar a Tabela é
 * gravar uma versão nova.
 */
@Entity
@Table(name = "price_table_version")
public class PriceTableVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * LAZY (decisão 2A da T3.2): o padrão do JPA para {@code @ManyToOne} é EAGER, que buscaria a
     * Unidade em toda leitura de uma versão, precisando dela ou não. Com LAZY, o Hibernate põe aqui um
     * proxy que só tem o id; a Unidade só é lida se alguém chamar outro getter dela. Quando uma consulta
     * precisar das duas, ela pede as duas de uma vez ({@code join fetch}), e não uma por versão (N+1).
     */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "unit_id", nullable = false, updatable = false)
    private Unit unit;

    @Column(name = "valid_from", nullable = false, updatable = false)
    private Instant validFrom;

    // O mesmo @Embeddable duas vezes: sem os @AttributeOverride, os dois usariam as mesmas colunas
    // (tolerance_minutes, ...) e o Hibernate recusaria o mapeamento na subida.
    @Embedded
    @AttributeOverride(name = "toleranceMinutes", column = @Column(name = "car_tolerance_minutes"))
    @AttributeOverride(name = "firstHourPrice", column = @Column(name = "car_first_hour_price"))
    @AttributeOverride(name = "fractionMinutes", column = @Column(name = "car_fraction_minutes"))
    @AttributeOverride(name = "fractionPrice", column = @Column(name = "car_fraction_price"))
    @AttributeOverride(name = "dailyCap", column = @Column(name = "car_daily_cap"))
    private PriceRates car;

    @Embedded
    @AttributeOverride(name = "toleranceMinutes", column = @Column(name = "motorcycle_tolerance_minutes"))
    @AttributeOverride(name = "firstHourPrice", column = @Column(name = "motorcycle_first_hour_price"))
    @AttributeOverride(name = "fractionMinutes", column = @Column(name = "motorcycle_fraction_minutes"))
    @AttributeOverride(name = "fractionPrice", column = @Column(name = "motorcycle_fraction_price"))
    @AttributeOverride(name = "dailyCap", column = @Column(name = "motorcycle_daily_cap"))
    private PriceRates motorcycle;

    /** Para o Hibernate. */
    protected PriceTableVersion() {
    }

    /** {@code validFrom} vem do Clock da aplicação (T1.1): a versão vale a partir da gravação. */
    public PriceTableVersion(Unit unit, PriceRates car, PriceRates motorcycle, Instant validFrom) {
        this.unit = Objects.requireNonNull(unit);
        this.car = Objects.requireNonNull(car);
        this.motorcycle = Objects.requireNonNull(motorcycle);
        this.validFrom = Objects.requireNonNull(validFrom);
    }

    public Long getId() {
        return id;
    }

    public Unit getUnit() {
        return unit;
    }

    public Instant getValidFrom() {
        return validFrom;
    }

    public PriceRates getCar() {
        return car;
    }

    public PriceRates getMotorcycle() {
        return motorcycle;
    }

    /** Os valores que cobram este tipo de veículo: o tipo da Estadia escolhe carro ou moto. */
    public PriceRates ratesFor(VehicleType type) {
        return switch (type) {
            case CAR -> car;
            case MOTORCYCLE -> motorcycle;
        };
    }
}
