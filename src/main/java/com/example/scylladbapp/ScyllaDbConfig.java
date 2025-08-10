package com.example.scylladbapp;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.CqlSessionBuilder;
import com.datastax.oss.driver.api.core.config.DefaultDriverOption;
import com.datastax.oss.driver.api.core.config.DriverConfigLoader;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import java.util.List;
import java.net.InetSocketAddress;
import java.time.Duration;

@Configuration
public class ScyllaDbConfig {

    @Value("${scylladb.servers}")
    private List<String> servers;

    @Value("${scylladb.port}")
    private int port;

    @Value("${scylladb.keyspace}")
    private String keyspace;

    @Value("${scylladb.local-datacenter}")
    private String localDatacenter;

    @Value("${scylladb.username}")
    private String username;

    @Value("${scylladb.password}")
    private String password;

    @Value("${scylladb.request.timeout}")
    private int requestTimeoutSeconds;

    @Value("${scylladb.throttler.max-concurrent-requests}")
    private int throttlerMaxRequests;

    @Value("${scylladb.throttler.max-queue-size}")
    private int throttlerMaxQueueSize;

    @Bean
    public CqlSession cqlSession() {
        // Programmatically configure the driver. This includes a request timeout for startup
        // robustness and a request throttler to manage high-throughput data loading.
        DriverConfigLoader configLoader = DriverConfigLoader.programmaticBuilder()
                .withDuration(DefaultDriverOption.REQUEST_TIMEOUT, Duration.ofSeconds(requestTimeoutSeconds))
                // Use the built-in throttler to control load and prevent overwhelming the cluster.
                .withString(DefaultDriverOption.REQUEST_THROTTLER_CLASS, "ConcurrencyLimitingRequestThrottler")
                .withInt(DefaultDriverOption.REQUEST_THROTTLER_MAX_CONCURRENT_REQUESTS, throttlerMaxRequests)
                .withInt(DefaultDriverOption.REQUEST_THROTTLER_MAX_QUEUE_SIZE, throttlerMaxQueueSize)
                .build();

        CqlSessionBuilder builder = CqlSession.builder()
                .withConfigLoader(configLoader);

        for (String server : servers) {
            builder.addContactPoint(new InetSocketAddress(server.trim(), port));
        }

        return builder
                .withLocalDatacenter(localDatacenter)
                .withAuthCredentials(username, password)
                .build();
    }

    /**
     * A separate static inner class for database initialization.
     * This ensures that the CqlSession bean is created before we attempt to
     * execute CQL statements for schema creation.
     */
    @Configuration
    static class DatabaseInitializer {

        private final CqlSession cqlSession;
        private final String keyspace;
        private final String localDatacenter;
        private final int replicationFactor;

        @Autowired
        public DatabaseInitializer(@Lazy CqlSession cqlSession,
                                   @Value("${scylladb.keyspace}") String keyspace,
                                   @Value("${scylladb.local-datacenter}") String localDatacenter,
                                   @Value("${scylladb.replication-factor}") int replicationFactor) {
            this.cqlSession = cqlSession;
            this.keyspace = keyspace;
            this.localDatacenter = localDatacenter;
            this.replicationFactor = replicationFactor;
        }

        @PostConstruct
        public void initialize() {
            createKeyspace();
            createProductTable();
        }

        private void createKeyspace() {
            // For NetworkTopologyStrategy, you must specify the replication factor per datacenter.
            // A replication factor of 1 is appropriate for a single-node development setup.
            // For a production cluster, this should be higher (e.g., 3).
            cqlSession.execute("CREATE KEYSPACE IF NOT EXISTS " + keyspace +
                    " WITH replication = {'class': 'NetworkTopologyStrategy', '" + localDatacenter + "': " + replicationFactor + "}");
        }

        private void createProductTable() {
            cqlSession.execute("CREATE TABLE IF NOT EXISTS " + keyspace + ".product (id UUID PRIMARY KEY, name TEXT, category TEXT, price DOUBLE)");
            cqlSession.execute("CREATE INDEX IF NOT EXISTS product_category_idx ON " + keyspace + ".product (category)");
        }
    }
}
