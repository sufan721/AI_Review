// 本类所在的包：Mapper 层
package com.aireview.mapper;

// 推荐行为事件实体
import com.aireview.entity.NoteRecommendationEvent;
// MyBatis-Plus 基础 Mapper：提供 insert/selectList 等通用 CRUD
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/**
 * 推荐行为事件 Mapper：直接继承 BaseMapper，增删改查由 MyBatis-Plus 提供，无需手写 SQL。
 */
public interface NoteRecommendationEventMapper extends BaseMapper<NoteRecommendationEvent> {
}
