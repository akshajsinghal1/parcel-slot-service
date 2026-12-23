package dev.akshaj.parcelslots;

import java.time.Duration;
import java.util.List;

import com.github.dockerjava.api.model.Ulimit;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.mssqlserver.MSSQLServerContainer;
import org.testcontainers.utility.DockerImageName;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * Real SQL Server, Redis and Aerospike in Docker for integration tests. Image tags are pinned to match
 * compose.yaml, so tests run against the same versions as local and Kubernetes deployments.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    static final String SQL_SERVER_IMAGE = "mcr.microsoft.com/mssql/server:2022-latest";
    static final String REDIS_IMAGE = "redis:8.8-alpine";
    static final String AEROSPIKE_IMAGE = "aerospike/aerospike-server:8.1";

    /** Running SQL Server requires accepting Microsoft's EULA (Developer edition, free for dev and test). */
    @Bean
    @ServiceConnection
    MSSQLServerContainer sqlServerContainer() {
        return new MSSQLServerContainer(DockerImageName.parse(SQL_SERVER_IMAGE)).acceptLicense();
    }

    @Bean
    @ServiceConnection(name = "redis")
    GenericContainer<?> redisContainer() {
        return new GenericContainer<>(DockerImageName.parse(REDIS_IMAGE)).withExposedPorts(6379);
    }

    /** Aerospike stops at startup below 15,000 open files, and Docker 29 lowered the default limit to 1,024. */
    @Bean
    GenericContainer<?> aerospikeContainer() {
        return new GenericContainer<>(DockerImageName.parse(AEROSPIKE_IMAGE))
                .withExposedPorts(3000)
                .withCreateContainerCmdModifier(cmd ->
                        cmd.getHostConfig().withUlimits(List.of(new Ulimit("nofile", 15_000L, 15_000L))))
                .waitingFor(Wait.forLogMessage(".*soon there will be cake.*", 1))
                .withStartupTimeout(Duration.ofMinutes(2));
    }

    /** Aerospike has no Spring Boot service connection, so point the app at the container by hand. */
    @Bean
    DynamicPropertyRegistrar aerospikeProperties(GenericContainer<?> aerospikeContainer) {
        return registry -> {
            registry.add("slots.aerospike.host", aerospikeContainer::getHost);
            registry.add("slots.aerospike.port", () -> aerospikeContainer.getMappedPort(3000));
        };
    }
}
