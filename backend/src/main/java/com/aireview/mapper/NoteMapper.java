package com.aireview.mapper;

import com.aireview.entity.Note;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

// 项目搭建与数据持久化--9：MyBatis-Plus 提供笔记数据访问。
public interface NoteMapper extends BaseMapper<Note> {

    /** 删除事务内锁定本人笔记行并读取权威版本。 */
    @Select("SELECT * FROM note WHERE id = #{id} AND user_id = #{userId} FOR UPDATE")
    Note selectByIdAndUserIdForUpdate(@Param("id") Long id, @Param("userId") Long userId);

    /** 管理员跨用户删除时锁定任意笔记行。 */
    @Select("SELECT * FROM note WHERE id = #{id} FOR UPDATE")
    Note selectByIdForUpdate(@Param("id") Long id);

    /**
     * 新笔记复用被删除过的 id 时，把起点版本直接抬到历史墓碑之上。
     * 不能用 updateById：search_version 标了 @Version，会被乐观锁按「原值+1」处理而写不进去。
     */
    @Update("UPDATE note SET search_version = #{version} WHERE id = #{id}")
    int bumpSearchVersion(@Param("id") Long id, @Param("version") long version);
}
