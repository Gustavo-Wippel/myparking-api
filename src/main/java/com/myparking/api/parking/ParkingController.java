package com.myparking.api.parking;

import com.myparking.api.parking.dto.ParkingCheckinRequest;
import com.myparking.api.shared.error.ApiException;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// Erros: qualquer exceção daqui vira ProblemDetail no shared/error/GlobalExceptionHandler (ADR 0005).
@RequestMapping("/parking")
@RestController
public class ParkingController {

    /**
     * Ainda não implementado (o domínio de estacionamento é um ciclo futuro). O corpo já é validado:
     * um corpo inválido responde 400; um válido responde 501, em vez de um 200 vazio enganoso.
     */
    @PostMapping("checkin")
    public ResponseEntity<?> checkin(@Valid @RequestBody ParkingCheckinRequest body) {
        throw new ApiException(HttpStatus.NOT_IMPLEMENTED, "NOT_IMPLEMENTED", "O check-in ainda não foi implementado.");
    }
}
