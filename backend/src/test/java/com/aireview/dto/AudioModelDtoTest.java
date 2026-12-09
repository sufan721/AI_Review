package com.aireview.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** TTS / STT 模型配置的 JSON 往返与规范化测试。 */
class AudioModelDtoTest {

    @Test
    void ttsModelJsonRoundTripsVoiceAndCredentials() {
        TtsModel model = new TtsModel("cosy", "CosyVoice2", "https://api.siliconflow.cn/v1/",
            "sk-secret", "FunAudioLLM/CosyVoice2-0.5B", "FunAudioLLM/CosyVoice2-0.5B:alex", true);

        List<TtsModel> parsed = TtsModel.fromJson(TtsModel.toJson(List.of(model)));

        assertThat(parsed).hasSize(1);
        assertThat(parsed.get(0).id()).isEqualTo("cosy");
        assertThat(parsed.get(0).voice()).isEqualTo("FunAudioLLM/CosyVoice2-0.5B:alex");
        assertThat(parsed.get(0).apiKey()).isEqualTo("sk-secret");
        assertThat(parsed.get(0).enabled()).isTrue();
    }

    @Test
    void sttModelJsonRoundTripsModelName() {
        SttModel model = new SttModel("sense", "SenseVoice", "https://api.siliconflow.cn/v1",
            "sk-secret", "FunAudioLLM/SenseVoiceSmall", false);

        List<SttModel> parsed = SttModel.fromJson(SttModel.toJson(List.of(model)));

        assertThat(parsed).hasSize(1);
        assertThat(parsed.get(0).model()).isEqualTo("FunAudioLLM/SenseVoiceSmall");
        assertThat(parsed.get(0).enabled()).isFalse();
    }

    @Test
    void normalizeTrimsAndRemovesTrailingSlash() {
        TtsModel normalized = new TtsModel("", "", " https://api.siliconflow.cn/v1/ ",
            " sk-secret ", " FunAudioLLM/CosyVoice2-0.5B ", "", true).normalize();

        assertThat(normalized.id()).isEqualTo("FunAudioLLM/CosyVoice2-0.5B");
        assertThat(normalized.name()).isEqualTo(normalized.id());
        assertThat(normalized.baseUrl()).isEqualTo("https://api.siliconflow.cn/v1");
        assertThat(normalized.apiKey()).isEqualTo("sk-secret");
    }

    @Test
    void malformedModelJsonFallsBackToEmptyList() {
        assertThat(TtsModel.fromJson("{\"not\":\"array\"}")).isEmpty();
        assertThat(SttModel.fromJson("not-json")).isEmpty();
    }

    @Test
    void exposedOptionsDoNotContainCredentials() {
        TtsModel tts = new TtsModel("cosy", "CosyVoice2", "base", "secret", "model", "voice", true);
        SttModel stt = new SttModel("sense", "SenseVoice", "base", "secret", "model", true);

        assertThat(tts.toOption()).isEqualTo(new TtsModel.Option("cosy", "CosyVoice2", true));
        assertThat(stt.toOption()).isEqualTo(new SttModel.Option("sense", "SenseVoice", true));
    }
}
