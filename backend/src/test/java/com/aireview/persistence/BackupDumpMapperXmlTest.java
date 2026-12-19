package com.aireview.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** 白名单表与 XML 三组语句（select/delete/insert）必须一一对应，schema.sql 的每张表都必须显式归类。 */
class BackupDumpMapperXmlTest {

    @Test
    void everyWhitelistedTableHasThreeStatements() throws IOException {
        String xml = Files.readString(Path.of("src/main/resources/mapper/BackupDumpMapper.xml"));
        for (String table : BackupTables.ALL) {
            int occurrences = xml.split("table == '" + table + "'", -1).length - 1;
            assertEquals(3, occurrences, "表 " + table + " 的 XML 语句数不对");
        }
        assertFalse(xml.contains("table == 'backup_record'"), "备份记录表不应进入快照");
    }

    @Test
    void everySchemaTableIsBackedUpOrExplicitlyExcluded() throws IOException {
        Set<String> schemaTables = new HashSet<>();
        Matcher matcher = Pattern.compile("CREATE TABLE IF NOT EXISTS `([^`]+)`")
            .matcher(Files.readString(schemaPath()));
        while (matcher.find()) {
            schemaTables.add(matcher.group(1));
        }
        Set<String> classified = new HashSet<>(BackupTables.ALL);
        classified.addAll(BackupTables.EXCLUDED);
        assertEquals(schemaTables, classified,
            "schema.sql 新增表必须显式加入 BackupTables.ALL 或 BackupTables.EXCLUDED");
        assertFalse(BackupTables.ALL.stream().anyMatch(BackupTables.EXCLUDED::contains),
            "同一张表不能同时出现在备份白名单和排除清单");
    }

    private static Path schemaPath() {
        List<Path> candidates = List.of(
            Path.of("..", "docs", "sql", "schema.sql"),
            Path.of("docs", "sql", "schema.sql"));
        return candidates.stream()
            .map(Path::toAbsolutePath)
            .map(Path::normalize)
            .filter(Files::exists)
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("找不到 docs/sql/schema.sql"));
    }
}
