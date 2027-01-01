package com.maruseron.zeron.repl;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import javax.tools.ToolProvider;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class ReplAgentClientTest {
    @Test
    public void interruptsRunawayExecutionAndRecovers() throws Exception {
        final var outputDirectory = Path.of("dist").toAbsolutePath().normalize();
        Files.createDirectories(outputDirectory);
        compile(outputDirectory, "ZeronReplLoop", """
                public final class ZeronReplLoop {
                    public static Object[] run() {
                        while (true) {
                        }
                    }
                }
                """);
        compile(outputDirectory, "ZeronReplEcho", """
                public final class ZeronReplEcho {
                    public static Object[] run() {
                        return new Object[]{42};
                    }
                }
                """);
        final var failure = new AtomicReference<Throwable>();
        try (final var client = ReplAgentClient.start(outputDirectory)) {
            final var worker = new Thread(
                    () -> {
                        try {
                            client.evaluate("ZeronReplLoop", "run", List.of(), null, List.of(), _ -> {}, _ -> {});
                        } catch (final Throwable throwable) {
                            failure.set(throwable);
                        }
                    },
                    "repl-agent-interrupt-test");
            worker.start();
            for (var attempt = 0; attempt < 20 && worker.isAlive(); attempt++) {
                Thread.sleep(100);
                client.requestInterrupt();
            }
            worker.join(5_000);
            assertTrue("execution did not stop", !worker.isAlive());
            assertNotNull("runaway execution returned normally", failure.get());
            assertTrue(failure.get() instanceof ReplAgentClient.AgentException);
            assertTrue(((ReplAgentClient.AgentException) failure.get()).interrupted());

            client.reset();
            final var evaluation =
                    client.evaluate("ZeronReplEcho", "run", List.of(), null, List.of(), _ -> {}, _ -> {});
            assertNotNull(evaluation.value());
            assertTrue(evaluation.value().render(), evaluation.value().render().contains("42"));
        } finally {
            Files.deleteIfExists(outputDirectory.resolve("ZeronReplLoop.class"));
            Files.deleteIfExists(outputDirectory.resolve("ZeronReplEcho.class"));
        }
    }

    private static void compile(final Path outputDirectory, final String name, final String source) throws Exception {
        final var sourceFile = outputDirectory.resolve(name + ".java");
        Files.writeString(sourceFile, source, StandardCharsets.UTF_8);
        final var compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull("a JDK compiler is required for this test", compiler);
        final var result = compiler.run(null, null, null, "-d", outputDirectory.toString(), sourceFile.toString());
        assertTrue("test fixture failed to compile", result == 0);
        Files.deleteIfExists(sourceFile);
    }
}
