package dev.akshaj.parcelslots;

import org.springframework.boot.SpringApplication;

/**
 * Runs the app locally with SQL Server, Redis and Aerospike started automatically in Docker:
 * {@code ./mvnw spring-boot:test-run}
 */
public class TestParcelSlotServiceApplication {

    public static void main(String[] args) {
        SpringApplication.from(ParcelSlotServiceApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
