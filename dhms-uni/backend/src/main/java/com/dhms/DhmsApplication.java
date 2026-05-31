package com.dhms;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * DHMS-Uni backend entry point.
 *
 * One Spring Boot instance per node. The active profile (node1 / node2 / node3)
 * selects which application-*.properties file is loaded, which in turn binds
 * this instance to exactly one local Postgres database. There are no remote
 * JDBC connections from this process; cross-node reads/writes happen via
 * postgres_fdw inside the local database.
 */
@SpringBootApplication
public class DhmsApplication {

    public static void main(String[] args) {
        SpringApplication.run(DhmsApplication.class, args);
    }
}
