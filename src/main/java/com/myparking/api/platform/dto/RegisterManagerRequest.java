package com.myparking.api.platform.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** O primeiro Gestor de uma Empresa (RF-07): nome e e-mail. A senha, ele mesmo define pelo Convite. */
public record RegisterManagerRequest(
        @NotBlank @Size(max = 100) String name,
        @NotBlank @Email @Size(max = 254) String email) {
}
