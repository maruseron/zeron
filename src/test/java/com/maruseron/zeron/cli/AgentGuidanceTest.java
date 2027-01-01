package com.maruseron.zeron.cli;

import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class AgentGuidanceTest {
    @Test
    public void capabilityRegistryRoutesEveryEntryToAShippedGuideChapter() {
        final var capabilities = AgentCapabilities.load();
        assertFalse(capabilities.isEmpty());
        for (final var capability : capabilities) {
            try (final var guide = resource(capability.guideResource())) {
                assertNotNull(
                        "Missing shipped guide for " + capability.id() + ": " + capability.guideResource(), guide);
            } catch (final IOException exception) {
                throw new AssertionError(exception);
            }
        }
    }

    @Test
    public void capabilityRegistryKeepsTheSeededRankTwoEntry() {
        final var rankTwo = AgentCapabilities.load().stream()
                .filter(capability -> capability.id().equals("rank-2-generic-values"))
                .findFirst()
                .orElseThrow();
        assertTrue(rankTwo.capability(), rankTwo.capability().contains("Rank-2"));
        assertTrue(rankTwo.insteadOf(), rankTwo.insteadOf().contains("Monomorphizing"));
    }

    @Test
    public void agentGuidanceShipsCorrectionsAndTheCapabilityRouter() {
        final var guidance = read("agent/guidance.md");
        assertTrue(guidance, guidance.contains("`let mut` controls reassignment"));
        assertTrue(guidance, guidance.contains("## Capability router"));
        assertTrue(guidance, guidance.contains("rank-2 let-bound generic function values"));
    }

    @Test
    public void guideChaptersShipWithTheToolchain() {
        assertNotNull(resource("guide/13-generics.md"));
        assertNotNull(resource("guide/14-lambdas-and-function-values.md"));
        assertNotNull(resource("guide/39-command-reference.md"));
    }

    private static InputStream resource(final String path) {
        return AgentGuidanceTest.class.getClassLoader().getResourceAsStream(path);
    }

    private static String read(final String path) {
        try (final var stream = resource(path)) {
            assertNotNull("Missing resource " + path, stream);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (final IOException exception) {
            throw new AssertionError(exception);
        }
    }
}
