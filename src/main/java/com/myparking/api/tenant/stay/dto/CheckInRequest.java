package com.myparking.api.tenant.stay.dto;

import com.myparking.api.tenant.stay.LicensePlate;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * Corpo do Check-in ({@code POST /units/{id}/stays}, RF-06): placa, marca e modelo. O tipo do veículo
 * não é pedido: vem do modelo no Catálogo (RN-05). Nem o horário: é o do servidor (RN-08).
 *
 * <p>Marca e modelo existirem no Catálogo é conferido no service (RN-04), que conhece o Catálogo.
 */
public record CheckInRequest(

        @NotNull(message = "Placa é obrigatória")
        @Pattern(regexp = LicensePlate.INPUT_REGEX,
                message = "Placa deve estar no formato antigo (ABC1234) ou Mercosul (ABC1D23)")
        String licensePlate,

        @NotBlank(message = "Marca é obrigatória")
        String brand,

        @NotBlank(message = "Modelo é obrigatório")
        String model
) {
}
