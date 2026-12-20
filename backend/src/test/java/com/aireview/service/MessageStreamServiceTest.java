package com.aireview.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import com.aireview.controller.MessageStreamController;
import com.aireview.dto.MessageEvent;
import com.aireview.dto.MessageVO;
import com.aireview.util.UserContext;
import java.io.IOException;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@ExtendWith(MockitoExtension.class)
class MessageStreamServiceTest {
    @Mock private ImMessagePublisher publisher;

    @Test
    void publishGoesThroughMessageBus() {
        MessageStreamService service = new MessageStreamService(publisher);
        MessageVO message = new MessageVO(1L, 2L, 3L, "hi", LocalDateTime.now());
        MessageEvent event = new MessageEvent("new_message", 2L, message);

        service.publishToUser(7L, event);

        verify(publisher).publish(eq(7L), eq(event));
    }

    @Test
    void heartbeatRemovesOnlyTheFailedConnection() throws IOException {
        try (MockedConstruction<SseEmitter> connections = mockConstruction(SseEmitter.class)) {
            MessageStreamService service = new MessageStreamService(publisher);
            service.subscribe(7L);
            service.subscribe(7L);
            SseEmitter failed = connections.constructed().get(0);
            SseEmitter healthy = connections.constructed().get(1);
            IOException disconnected = new IOException("disconnected");
            doThrow(disconnected).when(failed).send(any(SseEmitter.SseEventBuilder.class));

            service.sendHeartbeats();
            service.sendHeartbeats();

            verify(failed).send(any(SseEmitter.SseEventBuilder.class));
            verify(failed).completeWithError(disconnected);
            verify(healthy, times(2)).send(any(SseEmitter.SseEventBuilder.class));
        }
    }

    @Test
    void heartbeatIsWrittenToTheEventStream() throws Exception {
        MessageStreamService service = new MessageStreamService(publisher);
        UserContext.set(7L);
        try {
            var mvc = standaloneSetup(new MessageStreamController(service)).build();
            var result = mvc.perform(get("/api/messages/stream"))
                .andExpect(request().asyncStarted())
                .andReturn();

            service.sendHeartbeats();

            assertThat(result.getResponse().getContentAsString()).contains(":heartbeat\n\n");
        } finally {
            UserContext.clear();
        }
    }
}
