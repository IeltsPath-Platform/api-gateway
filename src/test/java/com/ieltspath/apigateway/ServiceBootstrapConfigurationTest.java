package com.ieltspath.apigateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ServiceBootstrapConfigurationTest {
    private static final Set<String> BOOTSTRAP_KEYS = Set.of(
            "spring.application.name",
            "spring.config.import",
            "spring.cloud.config.fail-fast",
            "spring.cloud.config.retry.initial-interval",
            "spring.cloud.config.retry.multiplier",
            "spring.cloud.config.retry.max-interval",
            "spring.cloud.config.retry.max-attempts");

    private static final Map<String, Integer> SERVICE_PORTS = Map.ofEntries(
            Map.entry("api-gateway", 8080),
            Map.entry("library-service", 8081),
            Map.entry("content-service", 8082),
            Map.entry("assessment-service", 8083),
            Map.entry("access-service", 8084),
            Map.entry("user-service", 8085),
            Map.entry("learning-service", 8086),
            Map.entry("game-service", 8087),
            Map.entry("notification-service", 8088),
            Map.entry("community-service", 8089),
            Map.entry("grading-service", 8090),
            Map.entry("eureka-server", 8761));

    @Test
    void configServerClientsKeepOnlyBootstrapSettingsInLocalApplicationYaml() throws IOException {
        Path root = repositoryRoot();
        List<Path> localFiles = new ArrayList<>();
        for (String group : List.of("services", "infra")) {
            Path directory = root.resolve(group);
            if (!Files.isDirectory(directory)) {
                continue;
            }
            try (var modules = Files.list(directory)) {
                for (Path module : modules.filter(Files::isDirectory).toList()) {
                    if (module.getFileName().toString().equals("config-server")) {
                        continue;
                    }
                    for (String filename : List.of("application.yml", "application.yaml")) {
                        Path file = module.resolve("src/main/resources").resolve(filename);
                        if (Files.exists(file)) {
                            localFiles.add(file);
                        }
                    }
                }
            }
        }
        assertThat(localFiles).isNotEmpty();
        for (Path file : localFiles) {
            Properties properties = properties(file);
            List<String> runtimeKeys = properties.keySet().stream().map(String.class::cast)
                    .filter(key -> !BOOTSTRAP_KEYS.contains(key) && !key.matches("spring\\.config\\.import\\[\\d+]"))
                    .sorted().toList();
            assertThat(runtimeKeys).as("Runtime settings belong in Config Repo, not %s", root.relativize(file)).isEmpty();
            String service = properties.getProperty("spring.application.name");
            assertThat(service).isEqualTo(file.getParent().getParent().getParent().getParent().getFileName().toString());
            assertThat(properties).as("Config Server is required for %s runtime settings", service)
                    .containsEntry("spring.cloud.config.fail-fast", true);
            assertThat(properties.stringPropertyNames().stream()
                    .filter(key -> key.equals("spring.config.import") || key.startsWith("spring.config.import["))
                    .map(properties::getProperty))
                    .as("Config Server import for %s", service)
                    .anyMatch(value -> value.contains("configserver:"));
            assertThat(root.resolve("infra/config-server/config-repo/" + service + ".yaml")).exists();
        }
    }

    @Test
    void runtimePortsAreOwnedByTheConfigRepositoryAndRemainOverridable() {
        Path configRepo = repositoryRoot().resolve("infra/config-server/config-repo");
        SERVICE_PORTS.forEach((service, port) -> assertThat(properties(configRepo.resolve(service + ".yaml")))
                .as("Runtime port for %s", service)
                .containsEntry("server.port", "${SERVER_PORT:" + port + "}"));
    }

    @Test
    void uniqueRuntimeSettingsRemainAvailableAfterRemovingLocalDefaults() {
        Path configRepo = repositoryRoot().resolve("infra/config-server/config-repo");
        assertThat(properties(configRepo.resolve("access-service.yaml")))
                .containsEntry("access.points.daily-earn-limit", "${ACCESS_POINTS_DAILY_EARN_LIMIT:20}");
        assertThat(properties(configRepo.resolve("library-service.yaml")))
                .containsEntry("library.srs.intervals-days[0]", 1)
                .containsEntry("library.srs.intervals-days[1]", 2)
                .containsEntry("library.srs.intervals-days[2]", 4)
                .containsEntry("library.srs.intervals-days[3]", 8)
                .containsEntry("library.srs.intervals-days[4]", 16);
        assertThat(properties(configRepo.resolve("learning-service.yaml")))
                .containsEntry("spring.data.redis.repositories.enabled", false)
                .containsEntry("management.health.redis.enabled", false)
                .containsEntry("spring.rabbitmq.publisher-confirm-type", "correlated")
                .containsEntry("spring.rabbitmq.publisher-returns", true)
                .containsEntry("spring.rabbitmq.template.mandatory", true);
    }

    @Test
    void serviceConfigsInheritSharedValuesInsteadOfDeclaringThemAgain() throws IOException {
        Path configRepo = repositoryRoot().resolve("infra/config-server/config-repo");
        Properties shared = properties(configRepo.resolve("application.yaml"));
        try (var files = Files.list(configRepo)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".yaml"))
                    .filter(path -> !path.getFileName().toString().equals("application.yaml")).toList()) {
                Properties service = properties(file);
                List<String> repeated = service.keySet().stream().map(String.class::cast)
                        .filter(key -> service.get(key).equals(shared.get(key)))
                        .sorted().toList();
                assertThat(repeated).as("Shared values should be inherited in %s", file.getFileName()).isEmpty();
            }
        }
    }

    private static Path repositoryRoot() {
        Path root = Path.of("../..").toAbsolutePath().normalize();
        assumeTrue(Files.isDirectory(root.resolve("infra/config-server/config-repo")),
                "Config Repo is available when the infrastructure submodule is checked out");
        return root;
    }

    private static Properties properties(Path file) {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new FileSystemResource(file));
        return yaml.getObject();
    }
}
