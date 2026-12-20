package com.aireview.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.aireview.common.BusinessException;
import com.aireview.dto.ConversationVO;
import com.aireview.dto.MessageVO;
import com.aireview.entity.Conversation;
import com.aireview.entity.ConversationMember;
import com.aireview.entity.ConversationMessage;
import com.aireview.entity.User;
import com.aireview.mapper.ConversationMapper;
import com.aireview.mapper.ConversationMemberMapper;
import com.aireview.mapper.ConversationMessageMapper;
import com.aireview.mapper.UserMapper;
import com.aireview.service.ImRedisCache;
import com.aireview.service.MessageStreamService;
import com.aireview.util.TransactionSynchronizationExecutor;
import com.aireview.util.UserContext;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@ExtendWith(MockitoExtension.class)
class DirectMessageServiceImplTest {
    @Mock private ConversationMapper conversationMapper;
    @Mock private ConversationMemberMapper memberMapper;
    @Mock private ConversationMessageMapper messageMapper;
    @Mock private UserMapper userMapper;
    @Mock private MessageStreamService messageStreamService;
    @Mock private ImRedisCache cache;

    private DirectMessageServiceImpl service;

    @BeforeEach
    void setUp() {
        UserContext.set(1L);
        service = new DirectMessageServiceImpl(conversationMapper, memberMapper, messageMapper,
            userMapper, messageStreamService, cache, new TransactionSynchronizationExecutor());
        lenient().when(cache.getConversations(anyLong())).thenReturn(null);
        lenient().when(cache.getMessages(anyLong())).thenReturn(null);
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
        UserContext.clear();
    }

    @Test
    void createRejectsSelf() {
        BusinessException exception = assertThrows(BusinessException.class, () -> service.create(1L));
        assertThat(exception.getCode()).isEqualTo(400);
    }

    @Test
    void createReusesExistingConversation() {
        when(userMapper.selectById(2L)).thenReturn(user(2L, "bob"));
        when(conversationMapper.selectOne(any())).thenReturn(conversation(5L, "1_2"));

        ConversationVO vo = service.create(2L);

        assertThat(vo.id()).isEqualTo(5L);
        assertThat(vo.peer().displayName()).isEqualTo("bob");
        verify(memberMapper, never()).insert(any(ConversationMember.class));
    }

    @Test
    void createNewConversationInsertsTwoMembers() {
        when(userMapper.selectById(2L)).thenReturn(user(2L, "bob"));
        when(conversationMapper.selectOne(any())).thenReturn(null);
        when(conversationMapper.selectById(any())).thenReturn(conversation(1L, "1_2"));

        service.create(2L);

        verify(conversationMapper).insert(any(Conversation.class));
        verify(memberMapper, times(2)).insert(any(ConversationMember.class));
    }

    @Test
    void messagesMarksConversationRead() {
        when(memberMapper.selectOne(any())).thenReturn(member(1L, 1L, 0L));
        when(messageMapper.selectList(any())).thenReturn(List.of(
            message(1L, 1L, 2L, "你好"), message(2L, 1L, 2L, "在吗")));

        service.messages(1L);

        ArgumentCaptor<ConversationMember> captor = ArgumentCaptor.forClass(ConversationMember.class);
        verify(memberMapper).updateById(captor.capture());
        assertThat(captor.getValue().getLastReadMessageId()).isEqualTo(2L);
    }

    @Test
    void sendPublishesOnlyToOtherMembers() {
        when(memberMapper.selectOne(any())).thenReturn(member(1L, 1L, 0L));
        when(messageMapper.selectById(any())).thenReturn(message(10L, 1L, 1L, "你好"));
        when(memberMapper.selectList(any())).thenReturn(List.of(
            member(1L, 1L, 0L), member(1L, 2L, 0L)));

        service.send(1L, "你好");

        verify(conversationMapper).touch(1L);
        verify(messageStreamService).publishToUser(eq(2L), any());
        verify(messageStreamService, never()).publishToUser(eq(1L), any());
    }

    @Test
    void listReturnsUnreadAndPreview() {
        when(memberMapper.selectList(any())).thenReturn(
            List.of(member(1L, 1L, 0L)),
            List.of(member(1L, 1L, 0L), member(1L, 2L, 0L)));
        when(conversationMapper.selectBatchIds(any())).thenReturn(List.of(conversation(1L, "1_2")));
        when(userMapper.selectBatchIds(any())).thenReturn(List.of(user(2L, "bob")));
        when(messageMapper.selectOne(any())).thenReturn(message(10L, 1L, 2L, "你好"));
        when(messageMapper.selectCount(any())).thenReturn(3L);

        List<ConversationVO> result = service.list();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).unreadCount()).isEqualTo(3L);
        assertThat(result.get(0).latestMessage()).isEqualTo("你好");
        assertThat(result.get(0).peer().displayName()).isEqualTo("bob");
    }

    @Test
    void listHitsCacheWithoutQueryingMysql() {
        when(cache.getConversations(1L)).thenReturn(List.of());

        List<ConversationVO> result = service.list();

        assertThat(result).isEmpty();
        verifyNoInteractions(memberMapper, conversationMapper, messageMapper, userMapper);
    }

    @Test
    void messagesHitsCacheWithoutQueryingMysql() {
        when(memberMapper.selectOne(any())).thenReturn(member(1L, 1L, 10L));
        when(cache.getMessages(1L)).thenReturn(List.of(
            new MessageVO(10L, 1L, 2L, "你好", LocalDateTime.now())));

        List<MessageVO> result = service.messages(1L);

        assertThat(result).hasSize(1);
        verify(messageMapper, never()).selectList(any());
    }

    @Test
    void sendEvictsMessagesAndConversationLists() {
        when(memberMapper.selectOne(any())).thenReturn(member(1L, 1L, 0L));
        when(messageMapper.selectById(any())).thenReturn(message(10L, 1L, 1L, "你好"));
        when(memberMapper.selectList(any())).thenReturn(List.of(
            member(1L, 1L, 0L), member(1L, 2L, 0L)));

        service.send(1L, "你好");

        verify(cache).evictMessages(1L);
        verify(cache).evictConversations(2L, 1L);
    }

    @Test
    void sendInvalidatesCachesBeforeNotifyingAfterCommit() {
        beginTransaction();
        prepareSend();

        service.send(1L, "你好");

        verify(cache, never()).evictMessages(1L);
        verify(cache, never()).evictConversations(any(Long[].class));
        verifyNoInteractions(messageStreamService);
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

        InOrder order = inOrder(cache, messageStreamService);
        order.verify(cache).evictMessages(1L);
        order.verify(cache).evictConversations(2L, 1L);
        order.verify(messageStreamService).publishToUser(eq(2L), any());
    }

    @Test
    void sendDoesNotPublishOrInvalidateOnRollback() {
        beginTransaction();
        prepareSend();

        service.send(1L, "你好");
        TransactionSynchronizationManager.getSynchronizations()
            .forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verify(cache, never()).evictMessages(1L);
        verify(cache, never()).evictConversations(any(Long[].class));
        verifyNoInteractions(messageStreamService);
    }

    @Test
    void creationAndReadInvalidateConversationCacheAfterCommit() {
        beginTransaction();
        when(userMapper.selectById(2L)).thenReturn(user(2L, "bob"));
        when(conversationMapper.selectOne(any())).thenReturn(conversation(5L, "1_2"));
        when(memberMapper.selectOne(any())).thenReturn(member(1L, 1L, 0L));
        when(messageMapper.selectList(any())).thenReturn(List.of(message(2L, 1L, 2L, "hi")));

        service.create(2L);
        service.messages(1L);

        verify(cache, never()).evictConversations(any(Long[].class));
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(cache).evictConversations(1L, 2L);
        verify(cache).evictConversations(1L);
    }

    private static void beginTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
    }

    private void prepareSend() {
        when(memberMapper.selectOne(any())).thenReturn(member(1L, 1L, 0L));
        when(messageMapper.selectById(any())).thenReturn(message(10L, 1L, 1L, "你好"));
        when(memberMapper.selectList(any())).thenReturn(List.of(
            member(1L, 1L, 0L), member(1L, 2L, 0L)));
    }

    private static User user(Long id, String username) {
        User user = new User();
        user.setId(id);
        user.setUsername(username);
        user.setNickname(username);
        user.setStatus(1);
        return user;
    }

    private static Conversation conversation(Long id, String directKey) {
        Conversation conversation = new Conversation();
        conversation.setId(id);
        conversation.setType("DIRECT");
        conversation.setDirectKey(directKey);
        conversation.setCreatedAt(LocalDateTime.now());
        conversation.setUpdatedAt(LocalDateTime.now());
        return conversation;
    }

    private static ConversationMember member(Long conversationId, Long userId, Long lastRead) {
        ConversationMember member = new ConversationMember();
        member.setId(1L);
        member.setConversationId(conversationId);
        member.setUserId(userId);
        member.setLastReadMessageId(lastRead);
        return member;
    }

    private static ConversationMessage message(Long id, Long conversationId, Long senderId, String content) {
        ConversationMessage message = new ConversationMessage();
        message.setId(id);
        message.setConversationId(conversationId);
        message.setSenderId(senderId);
        message.setContent(content);
        message.setCreatedAt(LocalDateTime.now());
        return message;
    }
}
