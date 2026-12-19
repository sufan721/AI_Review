package com.aireview.persistence;

import java.util.List;

/**
 * 参与快照的业务表白名单。
 *
 * <p>顺序同时是恢复时的写入顺序（父表在前），删除时逆序执行。
 * 不参与快照的表见 {@link #EXCLUDED}：{@code backup_record} 保留恢复历史，
 * {@code note_tombstone} 是 ES 版本账本，{@code note_recommendation_event} 是可丢弃的行为埋点，
 * 会话/消息/用量等表也不进入快照。
 * 新增表时，必须明确归入 ALL 或 EXCLUDED，并同步 BackupDumpMapper.xml 的三组语句；
 * 单测会校验 schema.sql 中每张表都被归类、且备份白名单与 XML 一一对应。
 */
public final class BackupTables {

    public static final List<String> ALL = List.of(
        "user",
        "sys_role",
        "sys_permission",
        "sys_user_role",
        "sys_role_permission",
        "sys_user_sso_binding",
        "sys_login_log",
        "sys_operation_log",
        "note",
        "document",
        "document_chunk",
        "knowledge_base",
        "knowledge_base_member",
        "knowledge_base_resource",
        "user_setting",
        "personal_access_token",
        "user_identity",
        "identity_provider",
        "instance_setting",
        "attachment",
        "attachment_blob");

    /** 明确不参与快照的表（与 ALL 互斥）；新增/调整时须与 schema.sql 一起评审。 */
    public static final List<String> EXCLUDED = List.of(
        "note_tombstone",
        "backup_record",
        "chat_session",
        "chat_message",
        "token_usage",
        "conversation",
        "conversation_member",
        "conversation_message",
        "note_recommendation_event");

    private BackupTables() {
    }
}
