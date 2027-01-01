package com.maruseron.zeron.cli;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class TestReportTest {
    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void rendersSummaryCountsAndOptionalFields() {
        final var document = TestReport.render(
                "unit",
                150,
                List.of(
                        new TestReport.Entry("app.passes", "test", "passed", 2),
                        new TestReport.Entry("app.fails", "test", "failed", 3, "boom", "", "", "", ""),
                        new TestReport.Entry("app.pending", "test", "skipped", 0, "", "later", "", "", ""),
                        new TestReport.Entry(
                                "app.fixture",
                                "compile-failure",
                                "passed",
                                118,
                                "",
                                "",
                                "cell/read_only.zn",
                                "ZR2014",
                                "read-only")));

        assertTrue(document, document.contains("\"schemaVersion\":1"));
        assertTrue(document, document.contains("\"target\":\"unit\""));
        assertTrue(document, document.contains("\"durationMillis\":150"));
        assertTrue(
                document,
                document.contains("\"summary\":{\"total\":4,\"passed\":2,\"failed\":1,\"errors\":0,\"skipped\":1}"));
        assertTrue(document, document.contains("\"message\":\"boom\""));
        assertTrue(document, document.contains("\"skipReason\":\"later\""));
        assertTrue(document, document.contains("\"fixture\":\"cell/read_only.zn\""));
        assertTrue(document, document.contains("\"expectedCode\":\"ZR2014\""));
        assertTrue(document, document.contains("\"expectedMessage\":\"read-only\""));
    }

    @Test
    public void readsEscapedRecordsInExecutionOrder() throws Exception {
        final var records = temporaryFolder.getRoot().toPath().resolve("records.tsv");
        Files.writeString(
                records,
                "app.passes\tpassed\t2\t\n" + "app.fails\tfailed\t4\tboom\\twith\\ttab and\\nnewline\n",
                StandardCharsets.UTF_8);

        final var entries = TestReport.readRecords(records);

        assertEquals(2, entries.size());
        assertEquals("app.passes", entries.getFirst().name());
        assertEquals("passed", entries.getFirst().status());
        assertEquals("app.fails", entries.get(1).name());
        assertEquals("boom\twith\ttab and\nnewline", entries.get(1).message());
    }

    @Test
    public void replacesTheDestinationAndCreatesParents() throws Exception {
        final var destination = temporaryFolder.getRoot().toPath().resolve("reports/nested/run.json");

        TestReport.write(destination, "{\"old\":true}\n");
        TestReport.write(destination, "{\"new\":true}\n");

        assertEquals("{\"new\":true}\n", Files.readString(destination, StandardCharsets.UTF_8));
    }

    @Test
    public void treatsAMissingRecordFileAsAnEmptyRun() throws Exception {
        final var missing = temporaryFolder.getRoot().toPath().resolve("absent.tsv");

        assertTrue(TestReport.readRecords(missing).isEmpty());
    }
}
