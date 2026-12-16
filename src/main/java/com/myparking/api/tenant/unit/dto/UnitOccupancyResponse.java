package com.myparking.api.tenant.unit.dto;

/**
 * As Vagas de uma Unidade (análise 005, RF-08; plano 005, T3.4): a tela inicial mostra, por Unidade, quantas
 * Vagas de carro e de moto estão livres. Junta a configuração (Capacidade, Política) com o estado vivo
 * (Ocupação).
 *
 * <pre>
 * { "id": 1, "name": "Centro", "address": "Rua XV, 100", "overCapacityAllowed": true,
 *   "car":        { "capacity": 40, "occupancy": 43, "available": 0 },
 *   "motorcycle": { "capacity": 10, "occupancy": 2,  "available": 8 } }
 * </pre>
 */
public record UnitOccupancyResponse(long id, String name, String address, boolean overCapacityAllowed,
                                    Spots car, Spots motorcycle) {

    /**
     * As Vagas de um tipo. {@code available} nunca é negativo (RN-06): com a Política "permitir", a
     * Ocupação passa da Capacidade, e o excedente aparece em {@code occupancy}, não num "-3".
     */
    public record Spots(int capacity, int occupancy, int available) {

        public static Spots of(int capacity, int occupancy) {
            return new Spots(capacity, occupancy, Math.max(0, capacity - occupancy));
        }
    }
}
