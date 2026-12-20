// 本类所在的包：日志相关组件
package com.aireview.logging;

// IO 异常：读取文件时捕获
import java.io.IOException;
// 随机访问文件：从文件尾部定位读取
import java.io.RandomAccessFile;
// 标准字符集
import java.nio.charset.StandardCharsets;
// 文件工具类：取大小、判断类型、列目录
import java.nio.file.Files;
// 路径对象
import java.nio.file.Path;
// 路径工具：解析日志文件路径
import java.nio.file.Paths;
// 可扩容列表
import java.util.ArrayList;
// 比较器：按时间倒序排序
import java.util.Comparator;
// HashSet：跨文件去重
import java.util.HashSet;
// 列表集合类型
import java.util.List;
// Locale：大小写转换固定语言环境
import java.util.Locale;
// Set 集合类型
import java.util.Set;
// 正则匹配器
import java.util.regex.Matcher;
// 正则：解析与脱敏
import java.util.regex.Pattern;
// 流式操作：列目录
import java.util.stream.Stream;
// 日志门面
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
// Spring 自动装配注解
import org.springframework.beans.factory.annotation.Autowired;
// Spring 配置注入注解
import org.springframework.beans.factory.annotation.Value;
// Spring 服务组件注解
import org.springframework.stereotype.Service;

/**
 * 日志技术--2：应用日志使用 {@code logback-spring.xml} 配置 Logback 文件输出。
 * 应用日志查询：直接读取 Logback 文件（默认 {@code logs/aireview.log}），不做数据库存储。
 *
 * <ul>
 *   <li>只读取配置的应用日志文件，不接受任意文件路径；</li>
 *   <li>在同一目录内匹配 Logback 滚动文件（如 {@code aireview.log.2026-11-28.0.log}），
 *       与当前文件合并后按时间倒序返回，禁止扫描无关文件、禁止跟随目录外符号链接；</li>
 *   <li>单次查询总读取量受限（默认最近 32MB），优先读取当前文件与最新滚动文件；</li>
 *   <li>文件不存在 / 为空时返回空列表，不抛 500；</li>
 *   <li>所有返回字段都经过敏感信息脱敏，避免泄露密码 / Token / Authorization / Cookie 等。</li>
 * </ul>
 */
@Service
public class LogQueryService {
    // 日志对象
    private static final Logger log = LoggerFactory.getLogger(LogQueryService.class);

    // 分页查询参数上限
    static final int MAX_SIZE = 100;
    static final int MAX_KEYWORD_LENGTH = 200;
    static final int MAX_TRACE_ID_LENGTH = 64;
    /** 单次查询最多读取的总字节数（跨当前文件与滚动文件累计）。 */
    private static final long DEFAULT_MAX_TOTAL_READ_BYTES = 32L * 1024 * 1024;

    /** 匹配 Logback 输出：时间 级别 [线程] [traceId=xxx] logger - message。 */
    private static final Pattern LOG_LINE = Pattern.compile(
        "^(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3})\\s+(\\S+)\\s+\\[[^\\]]*]\\s+\\[traceId=([^\\]]*)]\\s+(\\S+)\\s+-\\s+(.*)$");

    /** 滚动文件后缀：{@code .2026-11-28.0.log}。 */
    private static final Pattern ROLLING_SUFFIX = Pattern.compile("\\d{4}-\\d{2}-\\d{2}\\.\\d+\\.log");
    /** 从滚动文件名中提取日期与序号，用于按新旧排序。 */
    private static final Pattern ROLLING_KEY = Pattern.compile(".*\\.(\\d{4}-\\d{2}-\\d{2})\\.(\\d+)\\.log$");

    /** 敏感键值对：password / token / authorization / cookie / captcha / pat / jwt 等。 */
    private static final Pattern SENSITIVE = Pattern.compile(
        "(?i)\\b(password|passwd|pwd|secret|token|accesstoken|refreshtoken|authorization|cookie"
            + "|captcha|captchacode|captchakey|pat|jwt)\\b(\\s*[=:]\\s*)([^\\s,;\"'<>]+)");

    /** Bearer 令牌。 */
    private static final Pattern BEARER = Pattern.compile("(?i)(bearer\\s+)([a-z0-9._~+/=-]+)");

    /** 形如 xxx.yyy.zzz 的 JWT。 */
    private static final Pattern JWT = Pattern.compile("\\b[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\b");

    /** 时间戳格式为定宽 {@code yyyy-MM-dd HH:mm:ss.SSS}，字典序即时间序。 */
    private static final Comparator<LogEntry> NEWEST_FIRST =
        Comparator.comparing(LogEntry::timestamp).reversed();

    // 当前日志文件路径
    private final Path logFile;
    // 单次查询总读取上限
    private final long maxTotalReadBytes;
    /** 当前文件名 + "."，用于识别同名前缀的滚动文件。 */
    private final String rollingPrefix;

    // Spring 构造器：从配置读取日志文件名
    @Autowired
    public LogQueryService(@Value("${logging.file.name:logs/aireview.log}") String logFileName) {
        this(Paths.get(resolveLogFileName(logFileName)).toAbsolutePath().normalize(),
            DEFAULT_MAX_TOTAL_READ_BYTES);
    }

    /** 测试专用：直接指定日志文件，绕过 Spring 的日志路径配置。 */
    LogQueryService(Path logFile) {
        this(logFile, DEFAULT_MAX_TOTAL_READ_BYTES);
    }

    /** 测试专用：指定日志文件与总读取上限。 */
    LogQueryService(Path logFile, long maxTotalReadBytes) {
        this.logFile = logFile;
        this.maxTotalReadBytes = maxTotalReadBytes;
        // 拼滚动文件前缀：文件名 + "."
        String fileName = logFile.getFileName() == null ? "" : logFile.getFileName().toString();
        this.rollingPrefix = fileName + ".";
    }

    /** Spring Boot 初始化日志时会把实际文件路径写入 LOG_FILE 系统属性（绝对路径），优先使用以保证一致。 */
    private static String resolveLogFileName(String configured) {
        // 读系统属性 LOG_FILE，空则用配置值
        String resolved = System.getProperty("LOG_FILE");
        return resolved == null || resolved.isBlank() ? configured : resolved;
    }

    /**
     * 运行日志查询入口：对入参做安全钳制后，读取并合并当前文件与滚动文件、
     * 解析、筛选、按时间倒序排序，最后分页返回。
     *
     * @param page    页码，从 1 开始，最小钳制为 1
     * @param size    每页条数，钳制在 [1, {@link #MAX_SIZE}]
     * @param level   日志级别，非法值被忽略（当作不过滤）
     * @param keyword 关键字，超长截断，对消息与原始行做大小写不敏感匹配
     * @param traceId 精确匹配的 traceId，超长截断
     * @return 分页结果
     */
    public LogPage query(int page, int size, String level, String keyword, String traceId) {
        // 参数钳制：页码最小 1，每页条数夹在 [1, MAX_SIZE]
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), MAX_SIZE);
        // 级别、关键字、traceId 归一化 / 截断
        String safeLevel = normalizeLevel(level);
        String safeKeyword = truncate(keyword, MAX_KEYWORD_LENGTH);
        String safeTraceId = truncate(traceId, MAX_TRACE_ID_LENGTH);

        // 读取、解析、筛选、合并
        List<LogEntry> entries = collectAndMerge(safeLevel, safeKeyword, safeTraceId);
        // 跨文件统一按时间倒序；稳定排序，相同时间戳保持读取顺序
        entries.sort(NEWEST_FIRST);
        // 内存分页返回
        return paginate(entries, safePage, safeSize);
    }

    /**
     * 文件发现、跨文件读取、解析、筛选与去重；返回已合并的（未分页）日志条目。
     *
     * <p>按「最新优先」顺序遍历文件，共用一个读取预算 {@link #maxTotalReadBytes}，
     * 预算用尽即停止，避免一次查询读取过多内容；每个文件从尾部读最新的一段，
     * 逐行解析并去重（文件切换可能产生重复行），命中筛选条件的才保留。
     */
    private List<LogEntry> collectAndMerge(String level, String keyword, String traceId) {
        List<LogEntry> entries = new ArrayList<>();
        // 去重集合：按整行内容去重
        Set<String> seen = new HashSet<>();
        // 剩余读取预算
        long budget = maxTotalReadBytes;

        // 按最新优先遍历发现到的文件
        for (Path file : discoverLogFiles()) {
            // 预算用尽停止
            if (budget <= 0) {
                break;
            }
            long fileSize;
            try {
                fileSize = Files.size(file);
            } catch (IOException exception) {
                // 取大小失败跳过该文件
                continue;
            }
            if (fileSize <= 0) {
                continue;
            }
            // 本次读取字节数不超过预算与文件大小
            long readBytes = Math.min(budget, fileSize);
            // 从文件尾部读最新一段
            List<String> lines = readTailLines(file, readBytes);
            // 扣减预算
            budget -= readBytes;

            // 单个文件从尾部读取（lines 为旧→新），逆序遍历得到新→旧
            for (int i = lines.size() - 1; i >= 0; i--) {
                String line = lines.get(i);
                if (line.isBlank()) {
                    continue;
                }
                // 同一条日志因文件切换出现重复，去重
                if (!seen.add(line)) {
                    continue;
                }
                // 解析为日志条目
                LogEntry entry = parse(line);
                // 命中筛选条件才保留
                if (matches(entry, level, keyword, traceId)) {
                    entries.add(entry);
                }
            }
        }
        return entries;
    }

    /**
     * 发现当前文件与同目录下的滚动文件，按「最新优先」排序（当前文件最前）。
     *
     * <p>目录解析成真实路径后，仅接受当前文件本身和同名前缀、命名符合 Logback
     * 滚动规则的兄弟文件；任何解析到日志目录之外的文件（含符号链接）都被排除，
     * 扫描异常只记 warn、返回已发现的部分，不让一次查询因目录问题而 500。
     */
    private List<Path> discoverLogFiles() {
        List<Path> result = new ArrayList<>();
        // 取日志文件所在目录
        Path dir = logFile.getParent();
        if (dir == null) {
            // 没有父目录（文件就在工作目录）：是普通文件则加入
            if (Files.isRegularFile(logFile)) {
                result.add(logFile);
            }
            return result;
        }

        Path realDir;
        try {
            // 目录解析成真实路径（符号链接展开）
            realDir = dir.toRealPath();
        } catch (IOException exception) {
            // 目录不存在，自然没有可读文件
            return result;
        }

        // 当前文件本身是日志目录内的普通文件才加入
        if (Files.isRegularFile(logFile) && isSafeLogFile(logFile, realDir)) {
            result.add(logFile);
        }

        // 列出同目录下的滚动文件并按最新优先排序
        try (Stream<Path> stream = Files.list(dir)) {
            List<Path> rolling = stream
                .filter(path -> isRollingLogFile(path, realDir))
                .sorted(this::compareRollingNewestFirst)
                .toList();
            result.addAll(rolling);
        } catch (IOException exception) {
            log.warn("扫描日志滚动文件失败 dir={}", dir, exception);
        }
        return result;
    }

    /**
     * 只接受与当前文件同名前缀、且符合 Logback 滚动命名（{@code .yyyy-MM-dd.i.log}）
     * 的文件，并确认其为日志目录内的普通文件。
     */
    private boolean isRollingLogFile(Path path, Path realDir) {
        String name = path.getFileName().toString();
        // 前缀必须是当前文件名 + "."
        if (!name.startsWith(rollingPrefix)) {
            return false;
        }
        // 去掉前缀后剩下的后缀必须符合滚动命名
        String suffix = name.substring(rollingPrefix.length());
        if (!ROLLING_SUFFIX.matcher(suffix).matches()) {
            return false;
        }
        // 还要是普通文件且位于日志目录内
        return Files.isRegularFile(path) && isSafeLogFile(path, realDir);
    }

    /**
     * 禁止跟随解析到日志目录之外的符号链接：把候选路径解析成真实路径，
     * 只有其父目录与日志目录真实路径一致才算安全，否则拒绝读取。
     */
    private static boolean isSafeLogFile(Path candidate, Path realDir) {
        try {
            Path real = candidate.toRealPath();
            Path parent = real.getParent();
            return parent != null && parent.equals(realDir);
        } catch (IOException exception) {
            return false;
        }
    }

    /** 滚动文件比较器：按日期倒序、同日按序号倒序（序号越大越新），用于排序读取顺序。 */
    private int compareRollingNewestFirst(Path a, Path b) {
        String dateA = rollingDate(a);
        String dateB = rollingDate(b);
        // 日期不同按日期倒序
        if (!dateA.equals(dateB)) {
            return dateB.compareTo(dateA);
        }
        // 同日按序号倒序
        return Integer.compare(rollingIndex(b), rollingIndex(a));
    }

    /** 从滚动文件名提取日期（如 2026-11-28），提取失败返回空串。 */
    private static String rollingDate(Path path) {
        Matcher matcher = ROLLING_KEY.matcher(path.getFileName().toString());
        return matcher.matches() ? matcher.group(1) : "";
    }

    /** 从滚动文件名提取当天的滚动序号，提取失败返回 0。 */
    private static int rollingIndex(Path path) {
        Matcher matcher = ROLLING_KEY.matcher(path.getFileName().toString());
        return matcher.matches() ? Integer.parseInt(matcher.group(2)) : 0;
    }

    /**
     * 从文件尾部读取最多 {@code maxBytes} 字节，返回完整行（旧→新顺序）。
     *
     * <p>用 {@link RandomAccessFile} 定位到文件末尾往前 {@code maxBytes} 处读一段，
     * 拆行后跳过从文件中间开始的那条不完整首行，并去掉 Windows 的 {@code \r}；
     * 读取失败只记 warn、返回空列表，不让单个损坏文件拖垮整次查询。
     */
    private List<String> readTailLines(Path file, long maxBytes) {
        try {
            long fileSize = Files.size(file);
            if (fileSize == 0) {
                return List.of();
            }
            // 从文件末尾往前 maxBytes 处开始读
            long start = Math.max(0, fileSize - maxBytes);
            // 分配刚好容纳读取段的字节数组
            byte[] buffer = new byte[(int) (fileSize - start)];
            try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "r")) {
                // 定位并读满 buffer
                raf.seek(start);
                raf.readFully(buffer);
            }
            // 按 UTF-8 解码
            String content = new String(buffer, StandardCharsets.UTF_8);
            // 按换行拆分（保留末尾空串）
            String[] rawLines = content.split("\n", -1);
            List<String> lines = new ArrayList<>(rawLines.length);
            for (int i = 0; i < rawLines.length; i++) {
                // 从文件中间开始读，跳过第一条不完整的行
                if (start > 0 && i == 0) {
                    continue;
                }
                String line = rawLines[i];
                // 去掉 Windows 的 \r
                if (line.endsWith("\r")) {
                    line = line.substring(0, line.length() - 1);
                }
                lines.add(line);
            }
            return lines;
        } catch (IOException | RuntimeException exception) {
            log.warn("读取日志文件失败 file={}", file, exception);
            return List.of();
        }
    }

    /** 内存分页：按页码与每页条数截取子列表，越界返回空页，并计算是否还有下一页。 */
    private static LogPage paginate(List<LogEntry> entries, int page, int size) {
        int total = entries.size();
        // 起始下标
        int start = (page - 1) * size;
        // 越界返回空页
        if (start >= total) {
            return new LogPage(List.of(), page, size, total, false);
        }
        // 结束下标（不超过总数）
        int end = Math.min(start + size, total);
        List<LogEntry> items = new ArrayList<>(entries.subList(start, end));
        // page * size < total 表示还有下一页
        return new LogPage(items, page, size, total, page * size < total);
    }

    /**
     * 把一行日志解析成 {@link LogEntry}：匹配时间 / 级别 / traceId / logger / 消息五段，
     * 匹配成功就脱敏后返回；匹配失败（如堆栈续行）保留原行，其余字段给默认值。
     */
    private static LogEntry parse(String line) {
        Matcher matcher = LOG_LINE.matcher(line);
        if (matcher.matches()) {
            // 依次提取五段
            String timestamp = matcher.group(1);
            String level = matcher.group(2);
            String traceId = emptyToNull(matcher.group(3));
            String logger = matcher.group(4);
            String message = matcher.group(5);
            // 消息与整行都脱敏后返回
            return new LogEntry(timestamp, level, traceId, logger, redact(message), redact(line));
        }
        // 解析失败（例如堆栈续行）：保留原始行，其余字段给合理默认值
        return new LogEntry("", "INFO", null, "", redact(line), redact(line));
    }

    /** 按级别、关键字与 traceId 过滤单条日志，全部条件都满足才保留。 */
    private static boolean matches(LogEntry entry, String level, String keyword, String traceId) {
        // 级别不匹配则排除
        if (level != null && !level.equalsIgnoreCase(entry.level())) {
            return false;
        }
        // 关键字在消息 + 原始行里做大小写不敏感包含匹配
        if (keyword != null && !keyword.isBlank()) {
            String haystack = entry.message() + " " + entry.raw();
            if (!haystack.toLowerCase(Locale.ROOT).contains(keyword.toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        // traceId 精确匹配
        if (traceId != null && !traceId.isBlank()) {
            if (entry.traceId() == null || !entry.traceId().equals(traceId)) {
                return false;
            }
        }
        return true;
    }

    /** 规范化日志级别：去空白转大写，非法值返回 null（当作不过滤，而非当关键字）。 */
    private static String normalizeLevel(String level) {
        if (level == null || level.isBlank()) {
            return null;
        }
        String upper = level.trim().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "INFO", "WARN", "ERROR", "DEBUG", "TRACE" -> upper;
            default -> null; // 非法级别直接忽略，不当作关键字
        };
    }

    /** 去首尾空白并按最大长度截断，超长直接截掉（不含省略号），用于限制筛选条件长度。 */
    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    /** 空串转 null，使 traceId 里的空占位符统一表示「无 traceId」。 */
    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    /** 对日志文本脱敏：依次替换 Bearer Token、key=value / key: value 敏感键、JWT 为 {@code ***}。 */
    private static String redact(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        // 替换 Bearer Token
        String result = BEARER.matcher(value).replaceAll("$1***");
        // 替换 key=value / key: value 敏感键值
        result = SENSITIVE.matcher(result).replaceAll("$1$2***");
        // 替换 JWT
        result = JWT.matcher(result).replaceAll("***");
        return result;
    }
}
