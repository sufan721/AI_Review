package com.aireview.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LogQueryServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void logbackConfigurationIsWellFormedXml() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        try (InputStream config = getClass().getResourceAsStream("/logback-spring.xml")) {
            assertThat(config).isNotNull();
            assertThat(factory.newDocumentBuilder().parse(config).getDocumentElement().getTagName())
                .isEqualTo("configuration");
        }
    }

    private LogQueryService service(Path file) {
        return new LogQueryService(file);
    }

    private Path write(String filename, String... lines) throws Exception {
        Path file = tempDir.resolve(filename);
        Files.write(file, List.of(lines));
        return file;
    }

    private Path writeFile(String... lines) throws Exception {
        return write("test.log", lines);
    }

    private static String line(String ts, String level, String traceId, String logger, String message) {
        return ts + " " + String.format("%-5s", level) + " [main] [traceId=" + traceId + "] " + logger + " - " + message;
    }

    @Test
    void returnsEmptyWhenFileMissing() {
        LogPage page = service(tempDir.resolve("missing.log")).query(1, 20, null, null, null);
        assertThat(page.items()).isEmpty();
        assertThat(page.total()).isZero();
        assertThat(page.hasMore()).isFalse();
    }

    @Test
    void paginatesNewestFirst() throws Exception {
        writeFile(
            line("2026-11-28 20:10:12.700", "INFO", "t1", "a.b.C", "first"),
            line("2026-11-28 20:10:12.710", "INFO", "t2", "a.b.C", "second"),
            line("2026-11-28 20:10:12.720", "INFO", "t3", "a.b.C", "third"),
            line("2026-11-28 20:10:12.730", "INFO", "t4", "a.b.C", "fourth"),
            line("2026-11-28 20:10:12.740", "INFO", "t5", "a.b.C", "fifth"));

        LogPage page1 = service(tempDir.resolve("test.log")).query(1, 2, null, null, null);
        assertThat(page1.items()).hasSize(2);
        assertThat(page1.items().get(0).message()).isEqualTo("fifth");
        assertThat(page1.items().get(1).message()).isEqualTo("fourth");
        assertThat(page1.total()).isEqualTo(5);
        assertThat(page1.hasMore()).isTrue();

        LogPage page3 = service(tempDir.resolve("test.log")).query(3, 2, null, null, null);
        assertThat(page3.items()).hasSize(1);
        assertThat(page3.items().get(0).message()).isEqualTo("first");
        assertThat(page3.hasMore()).isFalse();
    }

    @Test
    void capsSizeAt100() throws Exception {
        writeFile(line("2026-11-28 20:10:12.700", "INFO", "t", "a.b.C", "x"));
        LogPage page = service(tempDir.resolve("test.log")).query(1, 200, null, null, null);
        assertThat(page.size()).isEqualTo(100);
    }

    @Test
    void filtersByLevel() throws Exception {
        writeFile(
            line("2026-11-28 20:10:12.700", "INFO", "t1", "a.b.C", "info-line"),
            line("2026-11-28 20:10:12.710", "WARN", "t2", "a.b.C", "warn-line"),
            line("2026-11-28 20:10:12.720", "ERROR", "t3", "a.b.C", "error-line"));

        LogPage page = service(tempDir.resolve("test.log")).query(1, 20, "ERROR", null, null);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).level()).isEqualTo("ERROR");
    }

    @Test
    void filtersByKeyword() throws Exception {
        writeFile(
            line("2026-11-28 20:10:12.700", "INFO", "t1", "a.b.C", "hello world"),
            line("2026-11-28 20:10:12.710", "INFO", "t2", "a.b.C", "goodbye"));

        LogPage page = service(tempDir.resolve("test.log")).query(1, 20, null, "hello", null);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).message()).contains("hello");
    }

    @Test
    void filtersByTraceId() throws Exception {
        writeFile(
            line("2026-11-28 20:10:12.700", "INFO", "abc-123", "a.b.C", "one"),
            line("2026-11-28 20:10:12.710", "INFO", "xyz-999", "a.b.C", "two"));

        LogPage page = service(tempDir.resolve("test.log")).query(1, 20, null, null, "abc-123");
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).traceId()).isEqualTo("abc-123");
    }

    @Test
    void redactsSensitiveContent() throws Exception {
        writeFile(
            line("2026-11-28 20:10:12.700", "INFO", "t", "a.b.C",
                "login password=hunter2 token=abc.def.ghi Authorization=Bearer xyz cookie=sess=123"));

        LogEntry entry = service(tempDir.resolve("test.log")).query(1, 20, null, null, null).items().get(0);
        assertThat(entry.message()).doesNotContain("hunter2", "abc.def.ghi", "xyz", "sess=123");
        assertThat(entry.raw()).doesNotContain("hunter2", "abc.def.ghi", "xyz", "sess=123");
        assertThat(entry.message()).contains("***");
    }

    @Test
    void keepsUnparsedLineWithDefaults() throws Exception {
        writeFile("this is not a log line at all");
        LogPage page = service(tempDir.resolve("test.log")).query(1, 20, null, null, null);
        assertThat(page.items()).hasSize(1);
        LogEntry entry = page.items().get(0);
        assertThat(entry.level()).isEqualTo("INFO");
        assertThat(entry.raw()).isEqualTo("this is not a log line at all");
        assertThat(entry.message()).isEqualTo("this is not a log line at all");
    }

    @Test
    void mergesCurrentAndRollingFiles() throws Exception {
        write("test.log.2026-11-27.0.log",
            line("2026-11-27 10:00:00.000", "INFO", "old1", "a.b.C", "old-line"));
        write("test.log",
            line("2026-11-28 10:00:00.000", "INFO", "new1", "a.b.C", "new-line"));

        LogPage page = service(tempDir.resolve("test.log")).query(1, 20, null, null, null);
        assertThat(page.total()).isEqualTo(2);
        assertThat(page.items()).extracting(LogEntry::message).containsExactly("new-line", "old-line");
    }

    @Test
    void sortsAcrossFilesByTimestampDesc() throws Exception {
        write("test.log.2026-11-28.0.log",
            line("2026-11-28 09:00:00.000", "INFO", "r1", "a.b.C", "roll-1"),
            line("2026-11-28 09:00:00.001", "INFO", "r2", "a.b.C", "roll-2"));
        write("test.log",
            line("2026-11-28 10:00:00.000", "INFO", "c1", "a.b.C", "cur-1"),
            line("2026-11-28 10:00:00.001", "INFO", "c2", "a.b.C", "cur-2"));

        LogPage page = service(tempDir.resolve("test.log")).query(1, 20, null, null, null);
        assertThat(page.items()).extracting(LogEntry::message)
            .containsExactly("cur-2", "cur-1", "roll-2", "roll-1");
    }

    @Test
    void paginatesAcrossFiles() throws Exception {
        write("test.log.2026-11-28.0.log",
            line("2026-11-28 09:00:00.000", "INFO", "r1", "a.b.C", "a"),
            line("2026-11-28 09:00:00.001", "INFO", "r2", "a.b.C", "b"));
        write("test.log",
            line("2026-11-28 10:00:00.000", "INFO", "c1", "a.b.C", "c"),
            line("2026-11-28 10:00:00.001", "INFO", "c2", "a.b.C", "d"));

        LogQueryService svc = service(tempDir.resolve("test.log"));
        LogPage page1 = svc.query(1, 3, null, null, null);
        assertThat(page1.items()).extracting(LogEntry::message).containsExactly("d", "c", "b");
        assertThat(page1.total()).isEqualTo(4);
        assertThat(page1.hasMore()).isTrue();

        LogPage page2 = svc.query(2, 3, null, null, null);
        assertThat(page2.items()).extracting(LogEntry::message).containsExactly("a");
        assertThat(page2.hasMore()).isFalse();
    }

    @Test
    void filtersApplyAcrossFiles() throws Exception {
        write("test.log.2026-11-28.0.log",
            line("2026-11-28 09:00:00.000", "ERROR", "trace-old", "a.b.C", "old error boom"),
            line("2026-11-28 09:00:00.001", "INFO", "other", "a.b.C", "old info"));
        write("test.log",
            line("2026-11-28 10:00:00.000", "ERROR", "trace-new", "a.b.C", "new error boom"),
            line("2026-11-28 10:00:00.001", "WARN", "other2", "a.b.C", "new warn"));

        LogQueryService svc = service(tempDir.resolve("test.log"));
        assertThat(svc.query(1, 20, "ERROR", null, null).total()).isEqualTo(2);
        assertThat(svc.query(1, 20, null, "boom", null).total()).isEqualTo(2);
        assertThat(svc.query(1, 20, null, null, "trace-new").total()).isEqualTo(1);
    }

    @Test
    void onlyReadsMatchingRollingNames() throws Exception {
        write("test.log", line("2026-11-28 10:00:00.000", "INFO", "c", "a.b.C", "current"));
        write("test.log.2026-11-28.0.log", line("2026-11-28 09:00:00.000", "INFO", "r", "a.b.C", "rolling"));
        write("other.log", line("2026-11-28 11:00:00.000", "INFO", "o", "a.b.C", "unrelated"));
        write("test.log.bak", line("2026-11-28 12:00:00.000", "INFO", "b", "a.b.C", "backup"));
        write("test.log.2026-11-28.0.log.gz", line("2026-11-28 08:00:00.000", "INFO", "g", "a.b.C", "gzip"));

        LogPage page = service(tempDir.resolve("test.log")).query(1, 20, null, null, null);
        assertThat(page.items()).extracting(LogEntry::message).containsExactly("current", "rolling");
    }

    @Test
    void respectsTotalReadSizeLimit() throws Exception {
        write("test.log.2026-11-28.0.log",
            line("2026-11-28 09:00:00.000", "INFO", "r", "a.b.C", "old-line"));
        Path current = write("test.log",
            line("2026-11-28 10:00:00.000", "INFO", "c", "a.b.C", "new-line"));

        // 预算只够读当前文件，滚动文件应被跳过
        long budget = Files.size(current);
        LogPage page = new LogQueryService(current, budget).query(1, 20, null, null, null);

        assertThat(page.items()).extracting(LogEntry::message).containsExactly("new-line");
    }

    @Test
    void deduplicatesRepeatedLinesAcrossFiles() throws Exception {
        String duplicate = line("2026-11-28 09:00:00.000", "INFO", "r", "a.b.C", "same-line");
        write("test.log.2026-11-28.0.log", duplicate);
        write("test.log", duplicate);

        LogPage page = service(tempDir.resolve("test.log")).query(1, 20, null, null, null);
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items()).extracting(LogEntry::message).containsExactly("same-line");
    }
}
