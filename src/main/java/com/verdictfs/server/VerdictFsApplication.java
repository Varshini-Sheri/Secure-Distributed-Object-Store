package com.verdictfs.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Spring Boot entry point for a VerdictFS server node.
 *
 * Configuration is supplied via environment variables / application.properties
 * and bound into {@link VerdictFsProperties}. Run one process per node with a
 * distinct SERVER_ID and SERVER_PORT.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class VerdictFsApplication {
    public static void main(String[] args) {
        SpringApplication.run(VerdictFsApplication.class, args);
    }
}
