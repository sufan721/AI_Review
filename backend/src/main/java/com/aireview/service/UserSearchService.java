package com.aireview.service;

import com.aireview.dto.UserBriefVO;
import java.util.List;

/** 用户搜索（用于发起一对一聊天）。 */
public interface UserSearchService {
    List<UserBriefVO> search(String keyword);
}
