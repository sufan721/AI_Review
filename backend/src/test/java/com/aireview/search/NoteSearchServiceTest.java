package com.aireview.search;

import static org.assertj.core.api.Assertions.assertThat;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.aireview.dto.NoteCreateRequest;
import com.aireview.dto.NoteRecommendationRequest;
import com.aireview.dto.NoteRecommendationVO;
import com.aireview.entity.Note;
import com.aireview.mapper.NoteMapper;
import com.aireview.mapper.NoteTombstoneMapper;
import com.aireview.service.impl.NoteServiceImpl;
import com.aireview.support.AbstractIntegrationTest;
import com.aireview.util.UserContext;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.ImageFromDockerfile;

/**
 * 全文搜索核心语义测试：用 Testcontainers 起带 IK 的 ES（镜像内容与 deploy/elasticsearch/Dockerfile 一致），
 * 验证中文检索、版本化 tombstone 的防复活与复活、全量重建与孤儿对账。不 mock 真实 ES。
 */
class NoteSearchServiceTest extends AbstractIntegrationTest {

    private static final String INDEX = "note_search_test";

    private static final GenericContainer<?> ES = startEs();

    @DynamicPropertySource
    static void searchProperties(DynamicPropertyRegistry registry) {
        registry.add("ai-review.search.elasticsearch.host", ES::getHost);
        registry.add("ai-review.search.elasticsearch.port", ES::getFirstMappedPort);
        registry.add("ai-review.search.elasticsearch.index-name", () -> INDEX);
    }

    @Autowired
    private NoteSearchService service;

    @Autowired
    private NoteMapper noteMapper;

    @Autowired
    private ElasticsearchClient client;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private NoteRecommendationService recommendationService;

    @Autowired
    private NoteTombstoneMapper tombstoneMapper;

    @Autowired
    private NoteServiceImpl noteService;

    @BeforeEach
    void resetSearch() throws Exception {
        jdbcTemplate.execute("TRUNCATE TABLE `note`");
        jdbcTemplate.execute("TRUNCATE TABLE `note_tombstone`");
        try {
            client.indices().delete(d -> d.index(INDEX));
        } catch (Exception ignored) {
            // 索引不存在则忽略
        }
    }

    @Test
    void searchFindsChineseKeywordInContent() throws Exception {
        service.upsert(note(1, 100, "差旅报销流程", "本周报销差旅费用，含住宿与交通", 1));
        refresh();

        NoteSearchPage result = service.search(100, "报销", null, null, 1, 20);
        assertThat(result.noteIds()).contains(1L);
        assertThat(result.total()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void searchIsIsolatedByUser() throws Exception {
        service.upsert(note(1, 100, "A 的笔记", "机密内容", 1));
        service.upsert(note(2, 200, "B 的笔记", "机密内容", 1));
        refresh();

        assertThat(service.search(100, "机密内容", null, null, 1, 20).noteIds()).containsExactly(1L);
        assertThat(service.search(200, "机密内容", null, null, 1, 20).noteIds()).containsExactly(2L);
    }

    @Test
    void tombstoneBlocksLowerVersionAndAllowsHigherVersionRevive() throws Exception {
        service.upsert(note(1, 100, "T", "内容 v1", 1));
        service.delete(1, 2); // 删除版本 2 的 tombstone

        // 旧快照（版本 1）不得复活已删笔记
        service.upsert(note(1, 100, "T", "旧内容", 1));
        NoteSearchDoc doc = getDoc(1);
        assertThat(doc.deleted()).isTrue();
        assertThat(doc.searchVersion()).isEqualTo(2);

        // 更高版本（版本 3，如恢复流程分配）可覆盖 tombstone 复活
        service.upsert(note(1, 100, "T", "恢复内容", 3));
        doc = getDoc(1);
        assertThat(doc.deleted()).isFalse();
        assertThat(doc.searchVersion()).isEqualTo(3);
    }

    @Test
    void rebuildUpsertsNotesAndTombsOrphans() throws Exception {
        Note a = insertNote(100, "A", "报销差旅费用");
        service.upsert(a);
        Note b = insertNote(100, "B", "知识库管理");
        service.upsert(b);
        refresh();

        // 模拟「删除后 ES 同步失败」：MySQL 已删 A，但 ES 仍残留 A 的内容文档
        noteMapper.deleteById(a.getId());

        RebuildResult result = service.rebuildAll();
        assertThat(result.upserted()).isGreaterThanOrEqualTo(1);
        assertThat(result.orphaned()).isGreaterThanOrEqualTo(1);

        refresh();
        assertThat(service.search(100, "报销", null, null, 1, 20).noteIds()).isEmpty();
        assertThat(service.search(100, "知识库", null, null, 1, 20).noteIds()).contains(b.getId());
    }

    @Test
    void recommendsSimilarNotesOnlyForCurrentUser() throws Exception {
        Note current = insertNote(100, "差旅报销流程", "本周差旅报销：出差结束后七天内提交发票和审批单");
        Note similar = insertNote(100, "公司报销制度", "差旅报销需要提交发票，并经部门负责人审批");
        Note unrelated = insertNote(100, "Redis 缓存策略", "使用布隆过滤器处理缓存穿透与过期策略");
        Note archived = insertNote(100, "历史报销制度", "差旅报销需要提交发票，经过审批");
        archived.setIsArchived(true);
        Note otherUser = insertNote(200, "差旅报销制度", "差旅报销需要提交发票，经过审批");

        service.upsert(current);
        service.upsert(similar);
        service.upsert(unrelated);
        service.upsert(archived);
        service.upsert(otherUser);
        refresh();

        List<NoteRecommendationVO> result = recommendationService.recommend(100,
            new NoteRecommendationRequest(current.getId(), current.getTitle(), current.getContent(), 5));

        assertThat(result).extracting(NoteRecommendationVO::id).contains(similar.getId());
        assertThat(result).extracting(NoteRecommendationVO::id)
            .doesNotContain(current.getId(), unrelated.getId(), archived.getId(), otherUser.getId());
        assertThat(result.get(0).id()).isEqualTo(similar.getId());
    }

    @Test
    void recommendationNeedsEnoughText() {
        assertThat(recommendationService.recommend(100,
            new NoteRecommendationRequest(null, "短", "短", 5))).isEmpty();
    }

    @Test
    void rebuildOverridesHigherVersionTombstone() throws Exception {
        Note n = insertNote(100, "网络", "计算机网络");
        service.upsert(n);
        // 模拟数据库重置/回滚后 ES 残留了更高版本的删除标记：正常 upsert 会被版本守卫拒绝
        service.delete(n.getId(), 5);
        refresh();
        assertThat(getDoc(n.getId()).deleted()).isTrue();

        service.rebuildAll();
        refresh();

        NoteSearchDoc doc = getDoc(n.getId());
        assertThat(doc.deleted()).isFalse();
        assertThat(doc.searchVersion()).isEqualTo(1);
    }

    @Test
    void createdNoteStartsAboveStaleTombstoneWhenIdReused() throws Exception {
        // 用例 TRUNCATE 后新笔记会拿到 id=1；先放一个更高版本的历史墓碑，模拟 MySQL 重启后 id 被复用
        tombstoneMapper.upsert(1, 5);
        UserContext.set(100L);
        try {
            noteService.create(new NoteCreateRequest("网络", "计算机网络"));
        } finally {
            UserContext.clear();
        }
        refresh();

        NoteSearchDoc doc = getDoc(1);
        assertThat(doc.deleted()).isFalse();
        assertThat(doc.searchVersion()).isGreaterThan(5);
        assertThat(service.search(100, "网络", null, null, 1, 20).noteIds()).contains(1L);
    }

    private Note insertNote(long userId, String title, String content) {
        Note n = new Note();
        n.setUserId(userId);
        n.setTitle(title);
        n.setContent(content);
        n.setSearchVersion(1L);
        n.setContentVersion(1);
        n.setIndexStatus("PENDING");
        noteMapper.insert(n);
        return n;
    }

    private Note note(long id, long userId, String title, String content, long version) {
        Note n = new Note();
        n.setId(id);
        n.setUserId(userId);
        n.setTitle(title);
        n.setContent(content);
        n.setSearchVersion(version);
        return n;
    }

    private NoteSearchDoc getDoc(long id) throws Exception {
        return client.get(g -> g.index(INDEX).id(String.valueOf(id)), NoteSearchDoc.class).source();
    }

    private void refresh() throws Exception {
        client.indices().refresh(r -> r.index(INDEX));
    }

    private static GenericContainer<?> startEs() {
        ImageFromDockerfile image = new ImageFromDockerfile("aireview-es-ik:8.13.4", false)
            .withDockerfileFromBuilder(builder -> builder
                .from("docker.elastic.co/elasticsearch/elasticsearch:8.13.4")
                .run("bin/elasticsearch-plugin install --batch https://release.infinilabs.com/analysis-ik/stable/elasticsearch-analysis-ik-8.13.4.zip")
                .build());
        GenericContainer<?> container = new GenericContainer<>(image)
            .withEnv("discovery.type", "single-node")
            .withEnv("xpack.security.enabled", "false")
            .withEnv("xpack.security.http.ssl.enabled", "false")
            .withEnv("xpack.security.transport.ssl.enabled", "false")
            .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
            .withExposedPorts(9200)
            .waitingFor(Wait.forHttp("/_cluster/health").forPort(9200).forStatusCode(200)
                .withStartupTimeout(Duration.ofMinutes(4)));
        container.start();
        return container;
    }
}
