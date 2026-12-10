package com.aireview.controller;

import com.aireview.common.Result;
import com.aireview.dto.UserBriefVO;
import com.aireview.service.UserSearchService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户检索（任意登录用户可访问）：知识库邀请成员和一对一聊天发起会话共用。
 *
 * <p>只返回简要信息，必须带关键词，不提供「列出全部用户」的入口。
 */
@RestController
@RequestMapping("/api/users")
public class UserDirectoryController {

    private static final int MAX_LIMIT = 20;

    private final UserSearchService userSearchService;

    public UserDirectoryController(UserSearchService userSearchService) {
        this.userSearchService = userSearchService;
    }

    @GetMapping("/search")
    public Result<List<UserBriefVO>> search(
        @RequestParam(required = false, defaultValue = "") String keyword,
        @RequestParam(required = false, defaultValue = "10") int limit) {
        int size = Math.min(Math.max(limit, 1), MAX_LIMIT);
        return Result.ok(userSearchService.search(keyword).stream().limit(size).toList());
    }
}
