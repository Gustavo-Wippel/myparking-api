package com.myparking.api;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

// Sobe o contexto completo contra o Postgres local do docker-compose (perfil dev).
// Um teste com banco descartável (Testcontainers) chega na T6.1.
@SpringBootTest
@ActiveProfiles("dev")
class ApiApplicationTests {

	@Test
	void contextLoads() {
	}

}
