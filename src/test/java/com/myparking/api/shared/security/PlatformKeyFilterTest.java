package com.myparking.api.shared.security;

import com.myparking.api.shared.error.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * O filtro isolado, com requisições simuladas. O resolver aqui só anota a exceção recebida;
 * o formato final do 401 (com code e requestId) é conferido com a API rodando.
 */
class PlatformKeyFilterTest {

    private static final String KEY = "chave-ficticia-de-teste-com-mais-de-32-caracteres";

    private final List<Exception> resolved = new ArrayList<>();
    private final HandlerExceptionResolver recordingResolver = (request, response, handler, ex) -> {
        resolved.add(ex);
        return new ModelAndView();
    };
    private final PlatformKeyFilter filter = new PlatformKeyFilter(KEY, recordingResolver);

    @Test
    void refusesAShortKeyWithoutRevealingIt() {
        assertThatThrownBy(() -> new PlatformKeyFilter("curta-demais", recordingResolver))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32")
                .hasMessageNotContaining("curta-demais");
    }

    @Test
    void letsTheRightKeyThrough() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request("/platform/tenants", KEY), new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).as("a cadeia continuou").isNotNull();
        assertThat(resolved).isEmpty();
    }

    @Test
    void stopsTheChainWhenTheKeyIsMissing() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request("/platform/tenants", null), new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).as("a cadeia parou").isNull();
        assertRejectedWith("Chave da plataforma ausente.");
    }

    @Test
    void stopsTheChainWhenTheKeyIsWrong() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        // Só o último caractere diferente: a comparação não pode "quase aceitar".
        String almost = KEY.substring(0, KEY.length() - 1) + "X";
        filter.doFilter(request("/platform/tenants", almost), new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isNull();
        assertRejectedWith("Chave da plataforma inválida.");
    }

    @Test
    void protectsOnlyThePlatformPaths() throws Exception {
        assertThat(filter.shouldNotFilter(request("/platform", null))).isFalse();
        assertThat(filter.shouldNotFilter(request("/platform/tenants/123", null))).isFalse();
        assertThat(filter.shouldNotFilter(request("/parking/checkin", null))).isTrue();
        // Mesmo prefixo, outro caminho: não é /platform.
        assertThat(filter.shouldNotFilter(request("/platformx", null))).isTrue();
    }

    private void assertRejectedWith(String detail) {
        assertThat(resolved).singleElement().isInstanceOfSatisfying(ApiException.class, ex -> {
            assertThat(ex.getStatusCode().value()).isEqualTo(401);
            assertThat(ex.getBody().getProperties()).containsEntry("code", "PLATFORM_KEY_INVALID");
            assertThat(ex.getBody().getDetail()).isEqualTo(detail);
        });
    }

    private static MockHttpServletRequest request(String path, String key) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        request.setServletPath(path); // o que o Tomcat preenche, já decodificado
        if (key != null) {
            request.addHeader(PlatformKeyFilter.HEADER, key);
        }
        return request;
    }
}
