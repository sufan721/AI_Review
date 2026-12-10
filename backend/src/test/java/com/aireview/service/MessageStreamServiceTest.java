package com.aireview.service;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

import com.aireview.dto.MessageEvent;
import com.aireview.dto.MessageVO;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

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
}
