// 本类所在的包：service 实现层
package com.aireview.service.impl;

// 大屏缓存组件：负责 Redis 读取、回填与失效
import com.aireview.cache.DashboardCache;
// 业务异常：用户不存在等场景用于抛出统一错误
import com.aireview.common.BusinessException;
// 统一错误码枚举：此处用到 NOT_FOUND（404）
import com.aireview.common.ResultCode;
// 场景分布聚合行 DTO（scene/tokens/calls）
import com.aireview.dto.DashboardSceneRow;
// 存储占用聚合行 DTO（userId/bytes）
import com.aireview.dto.DashboardStorageRow;
// 趋势聚合行 DTO（bucket/tokens/calls）
import com.aireview.dto.DashboardTrendRow;
// 用户 Token 聚合行 DTO（userId/tokens/calls/lastActiveAt）
import com.aireview.dto.DashboardUserUsageRow;
// 大屏对外 DTO 集合（Overview/UserRow/Trend/UserDetail）
import com.aireview.dto.DashboardVO;
// Token 明细实体：用户详情里查询最近调用记录
import com.aireview.entity.TokenUsage;
// 用户实体：统计用户总数与按用户遍历
import com.aireview.entity.User;
// 大屏聚合查询 Mapper：只做 GROUP BY 的 SQL 入口
import com.aireview.mapper.DashboardMapper;
// Token 明细 Mapper：查询最近调用列表
import com.aireview.mapper.TokenUsageMapper;
// 用户 Mapper：查询全部用户
import com.aireview.mapper.UserMapper;
// 大屏服务接口（本类是其实现）
import com.aireview.service.DashboardService;
// 当前登录用户上下文：个人视角接口从这里拿 userId
import com.aireview.util.UserContext;
// MyBatis-Plus 条件构造器：构造最近调用查询条件
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
// Jackson 泛型反序列化类型引用：从缓存字符串还原对象
import com.fasterxml.jackson.core.type.TypeReference;
// 星期枚举：计算“本周周一”作为周趋势起点
import java.time.DayOfWeek;
// 本地日期：用于“今天”等自然日计算
import java.time.LocalDate;
// 本地日期时间：趋势起点与 Overview 更新时间
import java.time.LocalDateTime;
// 年月对象：月趋势按自然月回退
import java.time.YearMonth;
// 日期时间格式化器：生成 bucket 标签（天/月）
import java.time.format.DateTimeFormatter;
// 可扩容列表：趋势标签与点位、用户列表
import java.util.ArrayList;
// 比较器：用户列表按指定指标排序
import java.util.Comparator;
// HashMap：userId -> 聚合行 的临时索引
import java.util.HashMap;
// 列表集合类型
import java.util.List;
// Locale：字符串转小写时固定语言环境，避免区域差异
import java.util.Locale;
// Map 集合类型
import java.util.Map;
// 对象工具：判断 range 参数是否为 null
import java.util.Objects;
// 函数式接口：把 UserRow 映射为 long 作为排序键
import java.util.function.ToLongFunction;
// 读取 application.yml 中的额度配置项
import org.springframework.beans.factory.annotation.Value;
// Spring 服务组件注解：注册为 Bean
import org.springframework.stereotype.Service;

/**
 * 数字大屏聚合实现。
 *
 * <p>核心口径：所有额度都按「单人额度 × 人数」计算，时间序列缺口补 0 保证折线连续；
 * 所有对外方法先走缓存（{@link DashboardCache}），未命中再查库并回填。
 */
@Service
public class DashboardServiceImpl implements DashboardService {

    // 天级 bucket 格式：yyyy-MM-dd
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    // 月级 bucket 格式：yyyy-MM
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");

    // 用户 Mapper：查用户总数与用户列表
    private final UserMapper userMapper;
    // Token 明细 Mapper：查单个用户的最近调用记录
    private final TokenUsageMapper tokenUsageMapper;
    // 大屏聚合 Mapper：所有 GROUP BY 统计查询
    private final DashboardMapper dashboardMapper;
    // 大屏缓存：读缓存/回填/失效
    private final DashboardCache dashboardCache;
    // 单人 Token 额度（配置注入，兜底 1 防止除零）
    private final long tokenQuotaPerUser;
    // 单人存储额度字节数（配置注入，兜底 1）
    private final long storageQuotaBytes;

    // 构造器：Spring 注入依赖与额度配置
    public DashboardServiceImpl(UserMapper userMapper, TokenUsageMapper tokenUsageMapper,
        DashboardMapper dashboardMapper, DashboardCache dashboardCache,
        // 单人 Token 额度，默认 200 万
        @Value("${ai-review.dashboard.token-quota-per-user:2000000}") long tokenQuotaPerUser,
        // 单人存储额度，默认 200MB（209715200 字节）
        @Value("${ai-review.dashboard.storage-quota-bytes:209715200}") long storageQuotaBytes) {
        this.userMapper = userMapper;
        this.tokenUsageMapper = tokenUsageMapper;
        this.dashboardMapper = dashboardMapper;
        this.dashboardCache = dashboardCache;
        // 额度至少为 1，避免后续除零或负额度
        this.tokenQuotaPerUser = Math.max(tokenQuotaPerUser, 1);
        this.storageQuotaBytes = Math.max(storageQuotaBytes, 1);
    }

    // 实现接口：返回顶部汇总卡片数据
    @Override
    public DashboardVO.Overview overview() {
        // 先走 Redis，未命中再查库并回填（见 DashboardCache）；缓存 key 固定为 "overview"
        return dashboardCache.getOrLoad("overview", new TypeReference<DashboardVO.Overview>() {
        }, this::computeOverview);
    }

    // 实际计算顶部汇总：缓存未命中时的回源逻辑
    private DashboardVO.Overview computeOverview() {
        // 查询全部用户（仅用于统计人数与额度基数）
        List<User> users = userMapper.selectList(null);
        // 全时段按用户汇总的 Token 用量（from 为 null 表示不限定起始时间）
        Map<Long, DashboardUserUsageRow> tokens = tokenMap(dashboardMapper, null);
        // 按用户汇总的存储占用
        Map<Long, DashboardStorageRow> storage = storageMap(dashboardMapper);
        // 今日（从今天零点起）按用户汇总的 Token 用量
        Map<Long, DashboardUserUsageRow> today = tokenMap(dashboardMapper, LocalDate.now().atStartOfDay());

        // 累加所有用户的 Token 用量得到全站已用 Token
        long tokenUsed = tokens.values().stream().mapToLong(DashboardUserUsageRow::getTokens).sum();
        // 累加所有用户的调用次数得到全站累计调用
        long totalCalls = tokens.values().stream().mapToLong(DashboardUserUsageRow::getCalls).sum();
        // 累加所有用户的存储字节数得到全站已用存储
        long storageUsed = storage.values().stream().mapToLong(DashboardStorageRow::getBytes).sum();
        // 累加今日各用户 Token 得到今日已用 Token
        long todayTokens = today.values().stream().mapToLong(DashboardUserUsageRow::getTokens).sum();
        // 累加今日各用户调用次数得到今日调用数
        long todayCalls = today.values().stream().mapToLong(DashboardUserUsageRow::getCalls).sum();
        // 活跃用户 = 有 Token 消耗记录的用户数
        int activeUsers = (int) tokens.values().stream().filter(row -> row.getTokens() > 0).count();

        // 全站 Token 总额度 = 单人额度 × 用户数
        long tokenQuota = tokenQuotaPerUser * users.size();
        // 全站存储总额度 = 单人额度 × 用户数
        long storageQuota = storageQuotaBytes * users.size();
        // 构造 Overview：剩余额度取 max(额度-已用, 0)，避免超支出现负数
        return new DashboardVO.Overview(users.size(), tokenUsed, tokenQuota,
            Math.max(tokenQuota - tokenUsed, 0), storageUsed, storageQuota,
            Math.max(storageQuota - storageUsed, 0), todayTokens, todayCalls, activeUsers, totalCalls,
            LocalDateTime.now());
    }

    // 实现接口：用户列表（支持关键字筛选与排序）
    @Override
    public List<DashboardVO.UserRow> users(String keyword, String sort, String order) {
        // 缓存 key 拼上筛选/排序参数，保证不同查询条件互不串缓存
        String suffix = "users:" + (keyword == null ? "" : keyword) + ":" + sort + ":" + order;
        // 走缓存，未命中时执行 computeUsers 回源
        return dashboardCache.getOrLoad(suffix, new TypeReference<List<DashboardVO.UserRow>>() {
        }, () -> computeUsers(keyword, sort, order));
    }

    // 实际计算用户列表
    private List<DashboardVO.UserRow> computeUsers(String keyword, String sort, String order) {
        // 查询全部用户
        List<User> users = userMapper.selectList(null);
        // 全时段 Token 用量汇总
        Map<Long, DashboardUserUsageRow> tokens = tokenMap(dashboardMapper, null);
        // 存储占用汇总
        Map<Long, DashboardStorageRow> storage = storageMap(dashboardMapper);

        // 关键字归一化：去首尾空格并转小写，便于忽略大小写匹配
        String needle = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        // 结果列表：预分配用户数容量
        List<DashboardVO.UserRow> rows = new ArrayList<>(users.size());
        // 逐个用户转换
        for (User user : users) {
            // 有关键字且用户名/昵称不匹配时跳过该用户
            if (!needle.isEmpty() && !matches(user, needle)) {
                continue;
            }
            // 命中的用户转为一行（补上该用户的 Token 与存储用量）
            rows.add(toRow(user, tokens.get(user.getId()), storage.get(user.getId())));
        }

        // 依据 sort 参数选择排序键：storage/calls，其它一律按 token
        ToLongFunction<DashboardVO.UserRow> key = switch (sort == null ? "" : sort) {
            case "storage" -> DashboardVO.UserRow::storageUsed;
            case "calls" -> DashboardVO.UserRow::callCount;
            default -> DashboardVO.UserRow::tokenUsed;
        };
        // 生成按该键比较的比较器
        Comparator<DashboardVO.UserRow> comparator = Comparator.comparingLong(key);
        // asc 升序，否则（含 desc/空）降序
        rows.sort("asc".equalsIgnoreCase(order) ? comparator : comparator.reversed());
        return rows;
    }

    // 实现接口：Token 消耗趋势
    @Override
    public DashboardVO.Trend trend(String granularity, Integer range, Long userId) {
        // 缓存 key 含粒度/范围/用户，避免不同维度串缓存；userId 为空代表全站
        String suffix = "trend:" + normalizeGranularity(granularity) + ":" + range + ":"
            + (userId == null ? "all" : userId);
        // 走缓存，未命中时回源计算
        return dashboardCache.getOrLoad(suffix, new TypeReference<DashboardVO.Trend>() {
        }, () -> computeTrend(granularity, range, userId));
    }

    // 实际计算趋势：生成连续时间桶标签，缺口补 0
    private DashboardVO.Trend computeTrend(String granularity, Integer range, Long userId) {
        // 归一化粒度（day/week/month，非法值按 day）
        String unit = normalizeGranularity(granularity);
        // 归一化范围（天默认 30、最大 90；周/月默认 12、最大 36）
        int size = normalizeRange(unit, range);
        // 标签列表：提前分配容量
        List<String> labels = new ArrayList<>(size);
        // 查询起始时间（会随粒度而变化）
        LocalDateTime from;

        // 周粒度：以本周周一为锚点，往前逐周生成周一日期标签
        if ("week".equals(unit)) {
            LocalDate monday = LocalDate.now().with(DayOfWeek.MONDAY);
            for (int i = size - 1; i >= 0; i--) {
                labels.add(monday.minusWeeks(i).format(DAY));
            }
            from = monday.minusWeeks(size - 1L).atStartOfDay();
        } else if ("month".equals(unit)) {
            // 月粒度：以本月为锚点，往前逐月生成 yyyy-MM 标签
            YearMonth current = YearMonth.now();
            for (int i = size - 1; i >= 0; i--) {
                labels.add(current.minusMonths(i).format(MONTH));
            }
            from = current.minusMonths(size - 1L).atDay(1).atStartOfDay();
        } else {
            // 天粒度（默认）：以今天为锚点，往前逐天生成 yyyy-MM-dd 标签
            LocalDate today = LocalDate.now();
            for (int i = size - 1; i >= 0; i--) {
                labels.add(today.minusDays(i).format(DAY));
            }
            from = today.minusDays(size - 1L).atStartOfDay();
        }

        // 依据粒度调用对应的聚合 SQL，拿到有数据的桶
        List<DashboardTrendRow> raw = switch (unit) {
            case "week" -> dashboardMapper.trendByWeek(from, userId);
            case "month" -> dashboardMapper.trendByMonth(from, userId);
            default -> dashboardMapper.trendByDay(from, userId);
        };
        // 桶标签 -> 聚合行 的索引，便于按顺序填充
        Map<String, DashboardTrendRow> byBucket = new HashMap<>();
        for (DashboardTrendRow row : raw) {
            byBucket.put(row.getBucket(), row);
        }

        // 点位列表：与标签一一对应
        List<DashboardVO.Trend.Point> points = new ArrayList<>(labels.size());
        // 累计 Token 与调用次数
        long totalTokens = 0;
        long totalCalls = 0;
        // 按标签顺序填充，缺失的桶补 0，保证折线连续
        for (String label : labels) {
            DashboardTrendRow row = byBucket.get(label);
            long tokensValue = row == null || row.getTokens() == null ? 0 : row.getTokens();
            long callsValue = row == null || row.getCalls() == null ? 0 : row.getCalls();
            totalTokens += tokensValue;
            totalCalls += callsValue;
            points.add(new DashboardVO.Trend.Point(label, tokensValue, callsValue));
        }
        return new DashboardVO.Trend(unit, points, totalTokens, totalCalls);
    }

    // 实现接口：单个用户详情
    @Override
    public DashboardVO.UserDetail userDetail(long userId) {
        // 走缓存，key 带 userId，未命中时回源
        return dashboardCache.getOrLoad("detail:" + userId,
            new TypeReference<DashboardVO.UserDetail>() {
            }, () -> computeUserDetail(userId));
    }

    // 实际计算用户详情
    private DashboardVO.UserDetail computeUserDetail(long userId) {
        // 按主键查用户
        User user = userMapper.selectById(userId);
        if (user == null) {
            // 用户不存在直接抛 404
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        // 全时段 Token 与存储汇总
        Map<Long, DashboardUserUsageRow> tokens = tokenMap(dashboardMapper, null);
        Map<Long, DashboardStorageRow> storage = storageMap(dashboardMapper);
        // 转为该用户的一行（额度进度等）
        DashboardVO.UserRow row = toRow(user, tokens.get(userId), storage.get(userId));

        // 场景分布：按场景聚合行映射为 VO，空值补 0
        List<DashboardVO.UserDetail.Scene> scenes = dashboardMapper.sceneBreakdown(userId).stream()
            .map(scene -> new DashboardVO.UserDetail.Scene(scene.getScene(),
                scene.getTokens() == null ? 0 : scene.getTokens(),
                scene.getCalls() == null ? 0 : scene.getCalls()))
            .toList();

        // 最近调用：查该用户最新 10 条 Token 明细
        List<DashboardVO.UserDetail.Call> recent = tokenUsageMapper.selectList(
                Wrappers.<TokenUsage>lambdaQuery()
                    .eq(TokenUsage::getUserId, userId)
                    .orderByDesc(TokenUsage::getCreatedAt)
                    .last("LIMIT 10"))
            .stream()
            // 明细映射为调用记录（token 空值补 0）
            .map(usage -> new DashboardVO.UserDetail.Call(usage.getScene(), usage.getModel(),
                usage.getTotalTokens() == null ? 0 : usage.getTotalTokens(), usage.getCreatedAt()))
            .toList();

        return new DashboardVO.UserDetail(row, scenes, recent);
    }

    // ---- 个人视角（普通用户）----

    // 实现接口：我的汇总
    @Override
    public DashboardVO.Overview personalOverview() {
        // 从登录上下文取当前用户 id（未登录会抛异常）
        long userId = UserContext.require();
        // 走缓存，key 带 userId
        return dashboardCache.getOrLoad("me:overview:" + userId,
            new TypeReference<DashboardVO.Overview>() {
            }, () -> computePersonalOverview(userId));
    }

    // 实际计算个人汇总：只统计当前用户
    private DashboardVO.Overview computePersonalOverview(long userId) {
        // 全时段、今日的 Token 汇总与存储汇总
        Map<Long, DashboardUserUsageRow> tokens = tokenMap(dashboardMapper, null);
        Map<Long, DashboardUserUsageRow> today = tokenMap(dashboardMapper, LocalDate.now().atStartOfDay());
        Map<Long, DashboardStorageRow> storage = storageMap(dashboardMapper);

        // 取出当前用户自己的三个聚合行（可能为 null）
        DashboardUserUsageRow mine = tokens.get(userId);
        DashboardUserUsageRow todayMine = today.get(userId);
        DashboardStorageRow storageMine = storage.get(userId);
        // 各类用量：没有记录按 0 处理
        long tokenUsed = mine == null ? 0 : mine.getTokens();
        long calls = mine == null ? 0 : mine.getCalls();
        long todayTokens = todayMine == null ? 0 : todayMine.getTokens();
        long todayCalls = todayMine == null ? 0 : todayMine.getCalls();
        long storageUsed = storageMine == null ? 0 : storageMine.getBytes();

        // 个人视角下「用户数」恒为 1，前端据此不展示全站字段；
        // 活跃用户用“是否有消耗”表示本人是否活跃
        return new DashboardVO.Overview(1, tokenUsed, tokenQuotaPerUser,
            Math.max(tokenQuotaPerUser - tokenUsed, 0), storageUsed, storageQuotaBytes,
            Math.max(storageQuotaBytes - storageUsed, 0), todayTokens, todayCalls,
            tokenUsed > 0 ? 1 : 0, calls, LocalDateTime.now());
    }

    // 实现接口：我的趋势
    @Override
    public DashboardVO.Trend personalTrend(String granularity, Integer range) {
        // 强制限定为当前用户：个人接口不接收 userId，避免越权查看他人趋势
        return trend(granularity, range, UserContext.require());
    }

    // 实现接口：我的详情
    @Override
    public DashboardVO.UserDetail personalDetail() {
        // 直接复用 userDetail，userId 固定为当前登录用户
        return userDetail(UserContext.require());
    }

    // ---- 内部工具 ----

    // 把 Mapper 返回的“按用户 Token 汇总”列表转成 userId -> 行 的映射，并空值补 0
    private Map<Long, DashboardUserUsageRow> tokenMap(DashboardMapper mapper, LocalDateTime from) {
        Map<Long, DashboardUserUsageRow> map = new HashMap<>();
        for (DashboardUserUsageRow row : mapper.sumTokensByUser(from)) {
            // 聚合结果可能为 NULL（无记录），统一补 0 方便求和
            row.setTokens(row.getTokens() == null ? 0 : row.getTokens());
            row.setCalls(row.getCalls() == null ? 0 : row.getCalls());
            map.put(row.getUserId(), row);
        }
        return map;
    }

    // 把“按用户存储汇总”列表转成 userId -> 行 的映射，并空值补 0
    private Map<Long, DashboardStorageRow> storageMap(DashboardMapper mapper) {
        Map<Long, DashboardStorageRow> map = new HashMap<>();
        for (DashboardStorageRow row : mapper.sumStorageByUser()) {
            row.setBytes(row.getBytes() == null ? 0 : row.getBytes());
            map.put(row.getUserId(), row);
        }
        return map;
    }

    // 把“用户 + Token 聚合 + 存储聚合”合成一行 UserRow
    private DashboardVO.UserRow toRow(User user, DashboardUserUsageRow usage, DashboardStorageRow storage) {
        // Token 用量与调用次数，聚合行缺失按 0
        long tokenUsed = usage == null || usage.getTokens() == null ? 0 : usage.getTokens();
        long calls = usage == null || usage.getCalls() == null ? 0 : usage.getCalls();
        long storageUsed = storage == null || storage.getBytes() == null ? 0 : storage.getBytes();
        // 组装一行：含用量、额度、剩余、百分比、最近活跃时间
        return new DashboardVO.UserRow(user.getId(), user.getUsername(), user.getNickname(),
            tokenUsed, tokenQuotaPerUser, Math.max(tokenQuotaPerUser - tokenUsed, 0),
            percent(tokenUsed, tokenQuotaPerUser),
            storageUsed, storageQuotaBytes, Math.max(storageQuotaBytes - storageUsed, 0),
            percent(storageUsed, storageQuotaBytes),
            calls, usage == null ? null : usage.getLastActiveAt());
    }

    // 用量百分比：上限 100（额度可超支，但进度条不溢出）
    private static double percent(long used, long quota) {
        if (quota <= 0) {
            return 0;
        }
        return Math.min(used * 100.0 / quota, 100.0);
    }

    // 判断用户是否命中关键字（用户名或昵称）
    private static boolean matches(User user, String needle) {
        return contains(user.getUsername(), needle) || contains(user.getNickname(), needle);
    }

    // 忽略大小写的子串包含判断，value 为空时不匹配
    private static boolean contains(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }

    // 粒度归一化：week/month 原样返回，其它（含 null/非法）一律按 day
    private static String normalizeGranularity(String granularity) {
        String unit = granularity == null ? "day" : granularity.trim().toLowerCase(Locale.ROOT);
        return switch (unit) {
            case "week", "month" -> unit;
            default -> "day";
        };
    }

    // 范围归一化：天默认 30、最大 90；周/月默认 12、最大 36；至少为 1
    private static int normalizeRange(String unit, Integer range) {
        int fallback = "day".equals(unit) ? 30 : 12;
        int max = "day".equals(unit) ? 90 : 36;
        if (Objects.isNull(range)) {
            return fallback;
        }
        return Math.min(Math.max(range, 1), max);
    }
}
