package com.aireview.service.impl;

import com.aireview.common.BusinessException;
import com.aireview.common.ResultCode;
import com.aireview.dto.ConversationVO;
import com.aireview.dto.MessageEvent;
import com.aireview.dto.MessageVO;
import com.aireview.dto.UserBriefVO;
import com.aireview.entity.Conversation;
import com.aireview.entity.ConversationMember;
import com.aireview.entity.ConversationMessage;
import com.aireview.entity.User;
import com.aireview.mapper.ConversationMapper;
import com.aireview.mapper.ConversationMemberMapper;
import com.aireview.mapper.ConversationMessageMapper;
import com.aireview.mapper.UserMapper;
import com.aireview.service.DirectMessageService;
import com.aireview.service.ImRedisCache;
import com.aireview.service.MessageStreamService;
import com.aireview.util.TransactionSynchronizationExecutor;
import com.aireview.util.UserContext;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DirectMessageServiceImpl implements DirectMessageService {
    private static final String TYPE_DIRECT = "DIRECT";
    private static final int PREVIEW_MAX = 60;

    private final ConversationMapper conversationMapper;
    private final ConversationMemberMapper memberMapper;
    private final ConversationMessageMapper messageMapper;
    private final UserMapper userMapper;
    private final MessageStreamService messageStreamService;
    private final ImRedisCache cache;
    private final TransactionSynchronizationExecutor transactionSync;

    public DirectMessageServiceImpl(ConversationMapper conversationMapper,
        ConversationMemberMapper memberMapper, ConversationMessageMapper messageMapper,
        UserMapper userMapper, MessageStreamService messageStreamService, ImRedisCache cache,
        TransactionSynchronizationExecutor transactionSync) {
        this.conversationMapper = conversationMapper;
        this.memberMapper = memberMapper;
        this.messageMapper = messageMapper;
        this.userMapper = userMapper;
        this.messageStreamService = messageStreamService;
        this.cache = cache;
        this.transactionSync = transactionSync;
    }

    @Override
    public List<ConversationVO> list() {
        Long userId = UserContext.require();
        List<ConversationVO> cached = cache.getConversations(userId);
        if (cached != null) {
            return cached;
        }
        List<ConversationMember> memberships = memberMapper.selectList(
            Wrappers.<ConversationMember>lambdaQuery().eq(ConversationMember::getUserId, userId));
        if (memberships.isEmpty()) {
            List<ConversationVO> empty = List.of();
            cache.putConversations(userId, empty);
            return empty;
        }
        List<Long> conversationIds = memberships.stream()
            .map(ConversationMember::getConversationId).distinct().toList();
        Map<Long, Conversation> conversations = conversationMapper.selectBatchIds(conversationIds).stream()
            .collect(Collectors.toMap(Conversation::getId, Function.identity()));
        Map<Long, User> peers = loadPeers(conversationIds, userId);
        Map<Long, ConversationMember> myMembership = memberships.stream()
            .collect(Collectors.toMap(ConversationMember::getConversationId, Function.identity()));

        List<ConversationVO> result = new ArrayList<>();
        for (Long conversationId : conversationIds) {
            Conversation conversation = conversations.get(conversationId);
            User peer = peers.get(conversationId);
            if (conversation == null || peer == null) {
                continue;
            }
            ConversationMessage latest = messageMapper.selectOne(
                Wrappers.<ConversationMessage>lambdaQuery()
                    .eq(ConversationMessage::getConversationId, conversationId)
                    .orderByDesc(ConversationMessage::getId).last("LIMIT 1"));
            long lastRead = lastRead(myMembership.get(conversationId));
            Long unread = messageMapper.selectCount(
                Wrappers.<ConversationMessage>lambdaQuery()
                    .eq(ConversationMessage::getConversationId, conversationId)
                    .gt(ConversationMessage::getId, lastRead)
                    .ne(ConversationMessage::getSenderId, userId));
            result.add(new ConversationVO(conversationId, toBrief(peer),
                latest == null ? "" : preview(latest.getContent()),
                unread == null ? 0 : unread, conversation.getUpdatedAt()));
        }
        result.sort(Comparator.comparing(ConversationVO::updatedAt,
            Comparator.nullsLast(Comparator.reverseOrder())));
        cache.putConversations(userId, result);
        return result;
    }

    @Override
    @Transactional
    public ConversationVO create(Long peerId) {
        Long userId = UserContext.require();
        if (peerId == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "用户 ID 不能为空");
        }
        if (peerId.equals(userId)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "不能与自己聊天");
        }
        User peer = userMapper.selectById(peerId);
        if (peer == null || !Integer.valueOf(1).equals(peer.getStatus())) {
            throw new BusinessException(ResultCode.NOT_FOUND, "用户不存在");
        }
        String directKey = directKey(userId, peerId);
        Conversation conversation = conversationMapper.selectOne(
            Wrappers.<Conversation>lambdaQuery().eq(Conversation::getDirectKey, directKey));
        if (conversation == null) {
            conversation = new Conversation();
            conversation.setType(TYPE_DIRECT);
            conversation.setDirectKey(directKey);
            conversationMapper.insert(conversation);
            insertMember(conversation.getId(), userId);
            insertMember(conversation.getId(), peerId);
            conversation = conversationMapper.selectById(conversation.getId());
        }
        ConversationVO vo = new ConversationVO(conversation.getId(), toBrief(peer), "", 0,
            conversation.getUpdatedAt());
        transactionSync.afterCommit(() -> cache.evictConversations(userId, peerId));
        return vo;
    }

    @Override
    @Transactional
    // 实时聊天与 WebSocket--4：重新进入私信时读取已保存的历史消息；当前不是 WebSocket。
    public List<MessageVO> messages(Long conversationId) {
        Long userId = UserContext.require();
        ConversationMember membership = requireMember(conversationId, userId);
        List<MessageVO> result = cache.getMessages(conversationId);
        if (result == null) {
            List<ConversationMessage> messages = messageMapper.selectList(
                Wrappers.<ConversationMessage>lambdaQuery()
                    .eq(ConversationMessage::getConversationId, conversationId)
                    .orderByAsc(ConversationMessage::getId));
            result = messages.stream().map(DirectMessageServiceImpl::toMessageVO).toList();
            cache.putMessages(conversationId, result);
        }
        if (!result.isEmpty()) {
            Long latestId = result.get(result.size() - 1).id();
            if (membership.getLastReadMessageId() == null || membership.getLastReadMessageId() < latestId) {
                membership.setLastReadMessageId(latestId);
                memberMapper.updateById(membership);
                transactionSync.afterCommit(() -> cache.evictConversations(userId));
            }
        }
        return result;
    }

    @Override
    @Transactional
    public MessageVO send(Long conversationId, String content) {
        Long userId = UserContext.require();
        requireMember(conversationId, userId);
        ConversationMessage message = new ConversationMessage();
        message.setConversationId(conversationId);
        message.setSenderId(userId);
        message.setContent(content.trim());
        messageMapper.insert(message);
        message = messageMapper.selectById(message.getId());

        conversationMapper.touch(conversationId);

        List<Long> recipientIds = memberMapper.selectList(
            Wrappers.<ConversationMember>lambdaQuery()
                .eq(ConversationMember::getConversationId, conversationId)).stream()
            .map(ConversationMember::getUserId)
            .filter(id -> !id.equals(userId))
            .toList();
        MessageVO vo = toMessageVO(message);
        List<Long> affectedUsers = new ArrayList<>(recipientIds);
        affectedUsers.add(userId);
        // 消息队列--3、项目搭建与数据持久化--12：提交后先失效缓存，再通知接收方。
        transactionSync.afterCommit(() -> {
            cache.evictMessages(conversationId);
            cache.evictConversations(affectedUsers.toArray(Long[]::new));
            for (Long recipientId : recipientIds) {
                messageStreamService.publishToUser(recipientId,
                    new MessageEvent("new_message", conversationId, vo));
            }
        });
        return vo;
    }

    private Map<Long, User> loadPeers(List<Long> conversationIds, Long userId) {
        List<ConversationMember> members = memberMapper.selectList(
            Wrappers.<ConversationMember>lambdaQuery()
                .in(ConversationMember::getConversationId, conversationIds));
        List<Long> peerIds = members.stream()
            .filter(member -> !member.getUserId().equals(userId))
            .map(ConversationMember::getUserId).distinct().toList();
        Map<Long, User> users = peerIds.isEmpty() ? Map.of()
            : userMapper.selectBatchIds(peerIds).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));
        Map<Long, User> result = new HashMap<>();
        for (ConversationMember member : members) {
            if (member.getUserId().equals(userId)) {
                continue;
            }
            User peer = users.get(member.getUserId());
            if (peer != null) {
                result.putIfAbsent(member.getConversationId(), peer);
            }
        }
        return result;
    }

    private ConversationMember requireMember(Long conversationId, Long userId) {
        ConversationMember member = memberMapper.selectOne(
            Wrappers.<ConversationMember>lambdaQuery()
                .eq(ConversationMember::getConversationId, conversationId)
                .eq(ConversationMember::getUserId, userId));
        if (member == null) {
            throw new BusinessException(ResultCode.FORBIDDEN);
        }
        return member;
    }

    private void insertMember(Long conversationId, Long userId) {
        ConversationMember member = new ConversationMember();
        member.setConversationId(conversationId);
        member.setUserId(userId);
        member.setLastReadMessageId(0L);
        memberMapper.insert(member);
    }

    private static long lastRead(ConversationMember member) {
        return member == null || member.getLastReadMessageId() == null ? 0L : member.getLastReadMessageId();
    }

    private static String directKey(long a, long b) {
        return Math.min(a, b) + "_" + Math.max(a, b);
    }

    private static String preview(String content) {
        if (content == null) {
            return "";
        }
        String text = content.replace('\n', ' ').trim();
        return text.length() <= PREVIEW_MAX ? text : text.substring(0, PREVIEW_MAX) + "…";
    }

    private static UserBriefVO toBrief(User user) {
        return new UserBriefVO(user.getId(), user.getUsername(), user.getNickname(), user.getAvatarUrl());
    }

    private static MessageVO toMessageVO(ConversationMessage message) {
        return new MessageVO(message.getId(), message.getConversationId(), message.getSenderId(),
            message.getContent(), message.getCreatedAt());
    }
}
