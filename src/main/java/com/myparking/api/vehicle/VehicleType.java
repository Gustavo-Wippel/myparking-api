package com.myparking.api.vehicle;

/**
 * Carro ou moto (análise 002, D5): define qual parte da Tabela de preços se aplica. O Check-in não
 * pede o tipo: ele vem do modelo escolhido no Catálogo de veículos (RN-05).
 */
public enum VehicleType {

    CAR("Outro (carro)"),
    MOTORCYCLE("Outro (moto)");

    private final String genericModel;

    VehicleType(String genericModel) {
        this.genericModel = genericModel;
    }

    /** O modelo genérico deste tipo, para o veículo que não está no catálogo (RN-04). */
    public String genericModel() {
        return genericModel;
    }
}
