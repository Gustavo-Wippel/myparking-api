package com.myparking.api.vehicle;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * O Catálogo de veículos (análise 002, D15 a D17; plano 002, T1.2): as marcas e os modelos aceitos
 * no Check-in, iguais para todas as Empresas. Vem do arquivo {@value #LOCATION}, versionado no git,
 * lido uma vez na inicialização e guardado em memória, imutável: nenhuma requisição toca em banco
 * nem em disco para consultá-lo.
 *
 * <p><b>Falha rápida (fail fast).</b> O arquivo é conferido ao carregar. Qualquer problema (marca
 * repetida, modelo sem tipo, marca sem o genérico de um tipo que fabrica...) impede a API de subir,
 * com todos os problemas na mensagem. É melhor não subir do que descobrir o erro no balcão, com um
 * Cliente esperando o Check-in.
 *
 * <p>A busca ignora maiúsculas e minúsculas, mas devolve os nomes como estão no catálogo: é isso que
 * a Estadia copia (RN-06), e não o que foi digitado.
 */
@Component
public class VehicleCatalog {

    private static final Logger log = LoggerFactory.getLogger(VehicleCatalog.class);

    static final String LOCATION = "vehicle-catalog.json";

    /** A marca para o que não está na lista: só tem os dois genéricos (RN-04). */
    static final String OTHER_BRAND = "Outra";

    public record Model(String name, VehicleType type) {
    }

    public record Brand(String name, List<Model> models) {
    }

    /** Um modelo encontrado: os nomes do catálogo e o tipo, que o Check-in copia para a Estadia. */
    public record Entry(String brand, String model, VehicleType type) {
    }

    /** O formato do arquivo: {@code {"brands": [...]}}. */
    record CatalogFile(List<Brand> brands) {
    }

    private final List<Brand> brands;

    /** marca (minúsculas) → modelo (minúsculas) → entrada. */
    private final Map<String, Map<String, Entry>> index;

    @Autowired
    public VehicleCatalog(JsonMapper jsonMapper) {
        this(read(jsonMapper, new ClassPathResource(LOCATION)));
        log.info("Catálogo de veículos carregado: {} marcas, {} modelos", brands.size(),
                index.values().stream().mapToInt(Map::size).sum());
    }

    /** Para os testes: um catálogo montado à mão passa pelas mesmas validações. */
    VehicleCatalog(List<Brand> brands) {
        List<String> problems = validate(brands);
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Catálogo de veículos inválido (" + LOCATION + "): "
                    + String.join("; ", problems) + ".");
        }
        this.brands = brands.stream()
                .map(brand -> new Brand(brand.name(), List.copyOf(brand.models())))
                .toList(); // toList() e List.copyOf: listas imutáveis, ninguém altera o catálogo depois
        Map<String, Map<String, Entry>> byBrand = new LinkedHashMap<>();
        for (Brand brand : this.brands) {
            Map<String, Entry> byModel = new LinkedHashMap<>();
            for (Model model : brand.models()) {
                byModel.put(key(model.name()), new Entry(brand.name(), model.name(), model.type()));
            }
            byBrand.put(key(brand.name()), Map.copyOf(byModel));
        }
        this.index = Map.copyOf(byBrand);
    }

    /** O modelo, se existir no catálogo; a comparação ignora maiúsculas, minúsculas e espaços nas pontas. */
    public Optional<Entry> find(String brand, String model) {
        if (brand == null || model == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(index.getOrDefault(key(brand), Map.of()).get(key(model)));
    }

    /** Todas as marcas, na ordem do arquivo (a "Outra" por último). */
    public List<Brand> brands() {
        return brands;
    }

    static List<Brand> read(JsonMapper jsonMapper, Resource resource) {
        try (InputStream in = resource.getInputStream()) {
            CatalogFile file = jsonMapper.readValue(in, CatalogFile.class);
            return file == null || file.brands() == null ? List.of() : file.brands();
        } catch (IOException | JacksonException e) {
            // Jackson 3 (o do Spring Boot 4): as exceções dele não são mais checked (JacksonException).
            throw new IllegalStateException("Catálogo de veículos ilegível (" + LOCATION + "): " + e.getMessage(), e);
        }
    }

    /** Todos os problemas de uma vez: quem corrige o arquivo vê a lista inteira, não um por subida. */
    static List<String> validate(List<Brand> brands) {
        List<String> problems = new ArrayList<>();
        if (brands == null || brands.isEmpty()) {
            problems.add("nenhuma marca");
            return problems;
        }
        Set<String> seenBrands = new HashSet<>();
        boolean hasOtherBrand = false;
        for (Brand brand : brands) {
            if (brand == null || isBlank(brand.name())) {
                problems.add("marca sem nome");
                continue;
            }
            String name = brand.name();
            if (!seenBrands.add(key(name))) {
                problems.add("marca repetida: " + name);
            }
            if (brand.models() == null || brand.models().isEmpty()) {
                problems.add("marca sem modelos: " + name);
                continue;
            }
            boolean isOtherBrand = key(name).equals(key(OTHER_BRAND));
            hasOtherBrand |= isOtherBrand;
            validateModels(name, brand.models(), isOtherBrand, problems);
        }
        if (!hasOtherBrand) {
            problems.add("falta a marca \"" + OTHER_BRAND + "\"");
        }
        return problems;
    }

    /**
     * Os genéricos acompanham o que a marca fabrica (refinamento da T1.2): a Honda tem "Outro (carro)"
     * e "Outro (moto)"; a Fiat, só "Outro (carro)"; a "Outra", os dois e nada além deles.
     */
    private static void validateModels(String brand, List<Model> models, boolean isOtherBrand, List<String> problems) {
        Set<String> seenModels = new HashSet<>();
        Set<VehicleType> made = EnumSet.noneOf(VehicleType.class);
        Set<VehicleType> generics = EnumSet.noneOf(VehicleType.class);
        for (Model model : models) {
            if (model == null || isBlank(model.name())) {
                problems.add("modelo sem nome em " + brand);
                continue;
            }
            String label = brand + " " + model.name();
            if (model.type() == null) {
                problems.add("modelo sem tipo: " + label);
                continue;
            }
            if (!seenModels.add(key(model.name()))) {
                problems.add("modelo repetido: " + label);
            }
            VehicleType genericOf = genericTypeOf(model.name());
            if (genericOf == null) {
                made.add(model.type());
            } else if (genericOf != model.type()) {
                problems.add("genérico com o tipo errado: " + label + " é " + model.type());
            } else {
                generics.add(model.type());
            }
        }
        if (isOtherBrand && !made.isEmpty()) {
            problems.add("a marca \"" + OTHER_BRAND + "\" só pode ter os modelos genéricos");
        }
        Set<VehicleType> expected = isOtherBrand ? EnumSet.allOf(VehicleType.class) : made;
        for (VehicleType type : expected) {
            if (!generics.contains(type)) {
                problems.add("falta o genérico \"" + type.genericModel() + "\" em " + brand);
            }
        }
        for (VehicleType type : generics) {
            if (!expected.contains(type)) {
                problems.add("genérico de um tipo que a marca não fabrica: " + brand + " " + type.genericModel());
            }
        }
    }

    private static VehicleType genericTypeOf(String modelName) {
        for (VehicleType type : VehicleType.values()) {
            if (key(type.genericModel()).equals(key(modelName))) {
                return type;
            }
        }
        return null;
    }

    /** Locale.ROOT: o minúsculo não depende do idioma da máquina (o "I" turco é o exemplo clássico). */
    private static String key(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
