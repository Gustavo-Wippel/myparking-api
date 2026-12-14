package com.myparking.api.shared.security;

import com.myparking.api.shared.error.ApiException;
import org.springframework.http.HttpStatus;

/**
 * 403 {@code ACCESS_DENIED} (ADR 0015): a Sessão vale, mas o Perfil não permite a ação (RN-14), ou a
 * requisição veio sem o token CSRF (T2.3).
 *
 * <p>401 × 403: o 401 diz "não sei quem você é" (faça login); o 403, "sei quem você é, e você não pode".
 */
public class ActionNotAllowedException extends ApiException {

    public ActionNotAllowedException() {
        super(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Você não tem permissão para esta ação.");
    }
}
