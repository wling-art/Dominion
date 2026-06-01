package cn.lunadeer.dominion.e2e;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.logging.Logger;

/**
 * JUnit 5 wrapper for Packet UI E2E tests.
 *
 * Runs the full E2E test suite as a single JUnit test.
 * Requires E2E_SERVER_HOST environment variable to be set.
 *
 * Example:
 *   E2E_SERVER_HOST=localhost ./gradlew :core:test --tests "cn.lunadeer.dominion.e2e.*"
 */
@EnabledIfEnvironmentVariable(named = "E2E_SERVER_HOST", matches = ".+")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Packet UI E2E Tests")
public class PacketUIE2ETestJUnit {

    private static final Logger LOG = Logger.getLogger(PacketUIE2ETestJUnit.class.getName());

    @Test
    @Order(1)
    @DisplayName("Full Packet UI E2E test suite")
    void runFullE2ESuite() throws Exception {
        String host = System.getenv("E2E_SERVER_HOST");
        int port = Integer.parseInt(System.getenv().getOrDefault("E2E_SERVER_PORT", "25565"));
        String username = System.getenv().getOrDefault("E2E_USERNAME", "E2ETestBot");

        LOG.info("Starting E2E test against " + host + ":" + port);

        PacketUIE2ETest test = new PacketUIE2ETest(host, port, username);
        // runAllTests() handles connect, all test scenarios, disconnect, and result printing
        // It calls System.exit(1) on failure, which JUnit will catch
        test.runAllTests();
    }
}
