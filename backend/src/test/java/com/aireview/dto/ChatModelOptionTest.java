package com.aireview.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 问答页 chat 模型选项由远端 /models 返回的模型 id 生成。 */
class ChatModelOptionTest {

    @Test
    void buildsOptionsFromRemoteModelIds() {
        List<ChatModelOption> options = ChatModelOption.fromRemoteIds(
            List.of("deepseek-chat", "deepseek-reasoner"));

        assertThat(options).containsExactly(
            new ChatModelOption("deepseek-chat", "deepseek-chat", true),
            new ChatModelOption("deepseek-reasoner", "deepseek-reasoner", true));
    }

    @Test
    void filtersBlankIdsAndKeepsFirstOccurrence() {
        List<ChatModelOption> options = ChatModelOption.fromRemoteIds(
            Arrays.asList(" qwen-plus ", "", null, "qwen-plus", "  "));

        assertThat(options).containsExactly(
            new ChatModelOption("qwen-plus", "qwen-plus", true));
    }

    @Test
    void returnsEmptyListWhenRemoteHasNoModels() {
        assertThat(ChatModelOption.fromRemoteIds(null)).isEmpty();
        assertThat(ChatModelOption.fromRemoteIds(List.of())).isEmpty();
    }
}
