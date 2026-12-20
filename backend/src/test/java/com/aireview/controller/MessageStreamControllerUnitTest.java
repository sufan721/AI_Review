package com.aireview.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import com.aireview.service.MessageStreamService;
import com.aireview.util.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class MessageStreamControllerUnitTest {
    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    @Test
    void tellsProxyNotToBufferEventStream() throws Exception {
        MessageStreamService service = mock(MessageStreamService.class);
        SseEmitter emitter = new SseEmitter();
        UserContext.set(7L);
        when(service.subscribe(7L)).thenReturn(emitter);

        ResponseEntity<SseEmitter> response = new MessageStreamController(service).stream();

        assertThat(response.getBody()).isSameAs(emitter);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.TEXT_EVENT_STREAM);
        assertThat(response.getHeaders().getFirst("X-Accel-Buffering")).isEqualTo("no");
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-cache");
    }

    @Test
    void startsAnAsyncEventStreamWithBufferingDisabled() throws Exception {
        MessageStreamService service = mock(MessageStreamService.class);
        SseEmitter emitter = new SseEmitter();
        UserContext.set(7L);
        when(service.subscribe(7L)).thenReturn(emitter);
        var mvc = standaloneSetup(new MessageStreamController(service)).build();

        MvcResult result = mvc.perform(get("/api/messages/stream"))
            .andExpect(request().asyncStarted())
            .andExpect(header().string("X-Accel-Buffering", "no"))
            .andReturn();
        assertThat(result.getResponse().getContentAsString()).contains(":connected");
        emitter.complete();
        mvc.perform(asyncDispatch(result)).andExpect(status().isOk());
    }
}
