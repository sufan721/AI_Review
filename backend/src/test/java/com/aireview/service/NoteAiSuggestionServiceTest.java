package com.aireview.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aireview.dto.NoteAiSuggestionRequest;
import com.aireview.dto.NoteAiSuggestionVO;
import com.aireview.dto.NoteRecommendationRequest;
import com.aireview.dto.RecommendationFeedbackRequest;
import com.aireview.dto.SectionPreference;
import com.aireview.index.ModelClientProvider;
import com.aireview.search.NoteRecommendationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class NoteAiSuggestionServiceTest {

    @Mock
    private ModelClientProvider modelClientProvider;

    @Mock
    private NoteRecommendationService noteRecommendationService;

    @Mock
    private NoteRecommendationFeedbackService recommendationFeedbackService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void includesSectionPreferencesInPromptAndRecordsShownEvents() {
        NoteAiSuggestionService service = new NoteAiSuggestionService(
            modelClientProvider, noteRecommendationService, recommendationFeedbackService, objectMapper);

        when(noteRecommendationService.recommend(eq(1L), any(NoteRecommendationRequest.class)))
            .thenReturn(List.of());
        when(recommendationFeedbackService.applicablePreferences(1L))
            .thenReturn(List.of(new SectionPreference("2.4 校验码", 2)));
        when(modelClientProvider.chatWithSystem(anyString(), anyString(), eq(ModelClientProvider.SCENE_CHAT)))
            .thenReturn("[{\"text\":\"海明码通过增加校验位来定位单个错误，需要说明校验覆盖关系。\","
                + "\"section\":\"2.4 校验码\"}]");

        List<NoteAiSuggestionVO> suggestions = service.suggest(1L, new NoteAiSuggestionRequest(
            null, "计算机组成原理", "## 2.4 校验码\n奇偶校验只能发现奇数个错误。", 1, List.of("2.4 校验码")));

        assertThat(suggestions).hasSize(1);
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(modelClientProvider).chatWithSystem(anyString(), prompt.capture(),
            eq(ModelClientProvider.SCENE_CHAT));
        assertThat(prompt.getValue()).contains("2.4 校验码（2 次）");

        ArgumentCaptor<RecommendationFeedbackRequest> feedback =
            ArgumentCaptor.forClass(RecommendationFeedbackRequest.class);
        verify(recommendationFeedbackService).record(eq(1L), feedback.capture());
        assertThat(feedback.getValue().action()).isEqualTo("SHOWN");
        assertThat(feedback.getValue().section()).isEqualTo("2.4 校验码");
    }
}
