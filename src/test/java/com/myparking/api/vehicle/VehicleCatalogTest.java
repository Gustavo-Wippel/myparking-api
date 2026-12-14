package com.myparking.api.vehicle;

import com.myparking.api.vehicle.VehicleCatalog.Brand;
import com.myparking.api.vehicle.VehicleCatalog.Entry;
import com.myparking.api.vehicle.VehicleCatalog.Model;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static com.myparking.api.vehicle.VehicleType.CAR;
import static com.myparking.api.vehicle.VehicleType.MOTORCYCLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VehicleCatalogTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Brand OTHER = new Brand("Outra",
            List.of(new Model("Outro (carro)", CAR), new Model("Outro (moto)", MOTORCYCLE)));

    @Test
    void theVersionedCatalogFollowsAllTheRules() {
        VehicleCatalog catalog = new VehicleCatalog(JSON);

        assertThat(catalog.brands()).hasSizeGreaterThan(10);
        assertThat(catalog.brands().getLast().name()).isEqualTo("Outra");
    }

    @Test
    void findIgnoresCaseAndSpacesButReturnsTheNamesOfTheCatalog() {
        VehicleCatalog catalog = new VehicleCatalog(JSON);

        assertThat(catalog.find("  fiat ", "ARGO")).contains(new Entry("Fiat", "Argo", CAR));
        assertThat(catalog.find("HONDA", "cg 160")).contains(new Entry("Honda", "CG 160", MOTORCYCLE));
        assertThat(catalog.find("outra", "outro (moto)")).contains(new Entry("Outra", "Outro (moto)", MOTORCYCLE));
    }

    @Test
    void whatIsNotInTheCatalogIsNotFound() {
        VehicleCatalog catalog = new VehicleCatalog(JSON);

        assertThat(catalog.find("Fiat", "Fusca")).isEmpty();
        assertThat(catalog.find("Fiat", "Outro (moto)")).as("a Fiat não fabrica moto").isEmpty();
        assertThat(catalog.find("Tesla", "Model 3")).isEmpty();
        assertThat(catalog.find(null, "Argo")).isEmpty();
        assertThat(catalog.find("Fiat", null)).isEmpty();
    }

    @Test
    void nobodyChangesTheCatalogAfterItIsLoaded() {
        VehicleCatalog catalog = new VehicleCatalog(JSON);

        assertThatThrownBy(() -> catalog.brands().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> catalog.brands().getFirst().models().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void aValidHandMadeCatalogIsAccepted() {
        Brand honda = new Brand("Honda", List.of(new Model("Civic", CAR), new Model("CG 160", MOTORCYCLE),
                new Model("Outro (carro)", CAR), new Model("Outro (moto)", MOTORCYCLE)));

        assertThat(new VehicleCatalog(List.of(honda, OTHER)).brands()).hasSize(2);
    }

    @Test
    void everyProblemOfTheFileIsReportedAtOnce() {
        List<Brand> broken = List.of(
                new Brand("Fiat", List.of(new Model("Argo", CAR), new Model("argo", CAR))),     // repetido, sem genérico
                new Brand("FIAT", List.of(new Model("Mobi", CAR), new Model("Outro (carro)", CAR))), // marca repetida
                new Brand("Yamaha", List.of(new Model("Factor 150", null))),                     // sem tipo
                new Brand("Kia", List.of(new Model("Picanto", CAR), new Model("Outro (carro)", CAR),
                        new Model("Outro (moto)", MOTORCYCLE))),                                  // não fabrica moto
                new Brand("BYD", List.of(new Model("Dolphin", CAR), new Model("Outro (carro)", MOTORCYCLE))));

        assertThatThrownBy(() -> new VehicleCatalog(broken))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("modelo repetido: Fiat argo")
                .hasMessageContaining("falta o genérico \"Outro (carro)\" em Fiat")
                .hasMessageContaining("marca repetida: FIAT")
                .hasMessageContaining("modelo sem tipo: Yamaha Factor 150")
                .hasMessageContaining("genérico de um tipo que a marca não fabrica: Kia Outro (moto)")
                .hasMessageContaining("genérico com o tipo errado: BYD Outro (carro) é MOTORCYCLE")
                .hasMessageContaining("falta a marca \"Outra\"");
    }

    @Test
    void theOtherBrandHasBothGenericsAndNothingElse() {
        Brand incomplete = new Brand("Outra", List.of(new Model("Outro (carro)", CAR), new Model("Fusca", CAR)));

        assertThatThrownBy(() -> new VehicleCatalog(List.of(incomplete)))
                .hasMessageContaining("a marca \"Outra\" só pode ter os modelos genéricos")
                .hasMessageContaining("falta o genérico \"Outro (moto)\" em Outra");
    }

    @Test
    void anEmptyCatalogIsRejected() {
        assertThatThrownBy(() -> new VehicleCatalog(List.of())).hasMessageContaining("nenhuma marca");
    }

    @Test
    void anUnreadableFileIsReportedClearly() {
        assertThatThrownBy(() -> VehicleCatalog.read(JSON, json("{ \"brands\": [ ")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("Catálogo de veículos ilegível (vehicle-catalog.json)");
        assertThatThrownBy(() -> VehicleCatalog.read(JSON,
                json("{\"brands\":[{\"name\":\"Scania\",\"models\":[{\"name\":\"R 450\",\"type\":\"TRUCK\"}]}]}")))
                .as("um tipo que não existe")
                .hasMessageStartingWith("Catálogo de veículos ilegível");
    }

    @Test
    void theFileOnTheClasspathIsTheOneLoaded() {
        assertThat(new ClassPathResource(VehicleCatalog.LOCATION).exists()).isTrue();
    }

    private static ByteArrayResource json(String content) {
        return new ByteArrayResource(content.getBytes(StandardCharsets.UTF_8));
    }
}
