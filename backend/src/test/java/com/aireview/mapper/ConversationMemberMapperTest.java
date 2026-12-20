package com.aireview.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.aireview.entity.ConversationMember;
import com.aireview.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

class ConversationMemberMapperTest extends AbstractIntegrationTest {
    @Autowired
    private ConversationMemberMapper mapper;

    @Test
    @Transactional
    void readPositionNeverMovesBackwards() {
        ConversationMember member = new ConversationMember();
        member.setConversationId(900000000001L);
        member.setUserId(1L);
        member.setLastReadMessageId(0L);
        mapper.insert(member);

        assertThat(mapper.advanceRead(member.getId(), 20L)).isEqualTo(1);
        assertThat(mapper.advanceRead(member.getId(), 10L)).isZero();
        assertThat(mapper.selectById(member.getId()).getLastReadMessageId()).isEqualTo(20L);
    }
}
