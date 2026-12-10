package com.aireview.service.impl;

import com.aireview.dto.UserBriefVO;
import com.aireview.entity.User;
import com.aireview.mapper.UserMapper;
import com.aireview.service.UserSearchService;
import com.aireview.util.UserContext;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class UserSearchServiceImpl implements UserSearchService {
    private final UserMapper userMapper;

    public UserSearchServiceImpl(UserMapper userMapper) {
        this.userMapper = userMapper;
    }

    @Override
    public List<UserBriefVO> search(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return List.of();
        }
        Long userId = UserContext.require();
        return userMapper.searchUsers(keyword.trim(), userId).stream().map(UserSearchServiceImpl::toBrief).toList();
    }

    private static UserBriefVO toBrief(User user) {
        return new UserBriefVO(user.getId(), user.getUsername(), user.getNickname(), user.getAvatarUrl());
    }
}
