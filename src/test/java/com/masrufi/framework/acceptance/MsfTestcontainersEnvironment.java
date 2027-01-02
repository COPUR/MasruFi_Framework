package com.masrufi.framework.acceptance;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Singleton Testcontainers environment (PostgreSQL + Apache Kafka KRaft + Redis) on a shared MSF network
 * using immutable SHA-256 digest-pinned images.
 */
public final class MsfTestcontainersEnvironment {

    public static final String TOPIC_ISLAMIC_EVENTS = "amanahfi.islamic.events";

    private static final String POSTGRES_DIGEST_IMAGE =
        "postgres@sha256:e5d2edd28b1f8d40a0a6c0c9cdc545b19b56a0d5d88f94bc11a97d970d4700d0";
    private static final String KAFKA_DIGEST_IMAGE =
        "apache/kafka@sha256:bff074a5d0051dbc0bbbcd25b045bb1fe84833ec0d3c7c965d1797dd289ec88f";
    private static final String REDIS_DIGEST_IMAGE =
        "redis@sha256:d146f83b1e0f02fc27c26a50cee39338c736674c5959db84363e6ae3cd9e02d2";

    private static final Network NETWORK = Network.newNetwork();

    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
        DockerImageName.parse(POSTGRES_DIGEST_IMAGE).asCompatibleSubstituteFor("postgres")
    )
        .withNetwork(NETWORK)
        .withNetworkAliases("msf-postgres")
        .withDatabaseName("masrufi_db")
        .withUsername("masrufi_test")
        .withPassword("masrufi_test_pw");

    private static final KafkaContainer KAFKA = new KafkaContainer(
        DockerImageName.parse(KAFKA_DIGEST_IMAGE).asCompatibleSubstituteFor("apache/kafka")
    )
        .withNetwork(NETWORK)
        .withNetworkAliases("msf-kafka")
        .withEnv("KAFKA_HEAP_OPTS", "-Xmx384m -Xms256m")
        .withStartupTimeout(Duration.ofSeconds(180))
        .withStartupAttempts(3);

    @SuppressWarnings("resource")
    private static final GenericContainer<?> REDIS = new GenericContainer<>(
        DockerImageName.parse(REDIS_DIGEST_IMAGE).asCompatibleSubstituteFor("redis")
    )
        .withNetwork(NETWORK)
        .withNetworkAliases("msf-redis")
        .withExposedPorts(6379)
        .withStartupTimeout(Duration.ofSeconds(30));

    static {
        POSTGRES.start();
        KAFKA.start();
        REDIS.start();
        ensureEventsTopicExists();
    }

    private MsfTestcontainersEnvironment() {}

    public static void ensureStarted() {
        if (!POSTGRES.isRunning() || !KAFKA.isRunning() || !REDIS.isRunning()) {
            throw new IllegalStateException("MSF Testcontainers stack is not running");
        }
    }

    public static void registerProperties(DynamicPropertyRegistry registry) {
        ensureStarted();
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");

        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("management.health.redis.enabled", () -> "true");

        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("masrufi.outbox.kafka.enabled", () -> "true");
        registry.add("masrufi.kill-switch.enabled", () -> "true");
        registry.add("masrufi.product-family-boundary.enabled", () -> "true");
        registry.add("masrufi.murabaha.asset-ownership.enabled", () -> "true");
    }

    public static KafkaConsumer<String, String> newEventsConsumer() {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "msf-acc-consumer-" + UUID.randomUUID());
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props);
        TopicPartition partition = new TopicPartition(TOPIC_ISLAMIC_EVENTS, 0);
        consumer.assign(List.of(partition));
        Map<TopicPartition, Long> endOffsets = consumer.endOffsets(List.of(partition));
        consumer.seek(partition, endOffsets.getOrDefault(partition, 0L));
        return consumer;
    }

    private static void ensureEventsTopicExists() {
        try (AdminClient admin = AdminClient.create(
            Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers())
        )) {
            if (!admin.listTopics().names().get(10, TimeUnit.SECONDS).contains(TOPIC_ISLAMIC_EVENTS)) {
                admin.createTopics(List.of(new NewTopic(TOPIC_ISLAMIC_EVENTS, 1, (short) 1)))
                    .all()
                    .get(10, TimeUnit.SECONDS);
            }
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to initialize Kafka topic " + TOPIC_ISLAMIC_EVENTS, ex);
        }
    }
}
