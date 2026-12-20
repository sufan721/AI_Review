package com.aireview.controller;

import com.aireview.common.BusinessException;
import com.aireview.common.Result;
import com.aireview.common.ResultCode;
import com.aireview.dto.AccessSetting;
import com.aireview.dto.GeneralSetting;
import com.aireview.dto.InstanceSettingVO;
import com.aireview.dto.ModelConfig;
import com.aireview.dto.ModelTestVO;
import com.aireview.dto.PersistenceSetting;
import com.aireview.dto.SttModel;
import com.aireview.dto.TtsModel;
import com.aireview.index.IndexingException;
import com.aireview.index.ModelClientProvider;
import com.aireview.logging.OperationLog;
import com.aireview.security.RequireRole;
import com.aireview.service.InstanceSettingService;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Locale;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理后台--后端：实例设置接口（对齐 memos 的 InstanceService 设置部分）。
 *
 * <p>除通用 KV 接口外，提供 GENERAL / ACCESS 两个类型安全的便捷接口，
 * 供管理后台直接读写布尔开关与访问模式，避免前端手拼 JSON。
 */
@RestController
@RequestMapping("/api/instance/settings")
public class InstanceSettingController {

    private final InstanceSettingService instanceSettingService;
    private final ModelClientProvider modelClientProvider;

    public InstanceSettingController(InstanceSettingService instanceSettingService,
        ModelClientProvider modelClientProvider) {
        this.instanceSettingService = instanceSettingService;
        this.modelClientProvider = modelClientProvider;
    }

    @GetMapping
    public Result<List<InstanceSettingVO>> list() {
        return Result.ok(instanceSettingService.list());
    }

    @GetMapping("/{name}")
    public Result<InstanceSettingVO> get(@PathVariable String name) {
        return Result.ok(instanceSettingService.get(name));
    }

    @PutMapping("/{name}")
    @OperationLog(module = "实例设置", action = "保存实例配置")
    public Result<InstanceSettingVO> upsert(@PathVariable @NotBlank String name,
        @RequestBody(required = false) InstanceSettingRequest request) {
        String value = request == null ? null : request.value();
        String description = request == null ? null : request.description();
        return Result.ok(instanceSettingService.upsert(name, value, description));
    }

    // ---- 类型安全便捷接口 ----

    /** 读取注册/密码登录开关；匿名可读，用于登录页判断是否展示注册入口。 */
    @GetMapping("/general")
    public Result<GeneralSetting> general() {
        return Result.ok(instanceSettingService.getGeneral());
    }

    /** 更新注册/密码登录开关；仅管理员。 */
    @PutMapping("/general")
    @OperationLog(module = "实例设置", action = "保存通用设置")
    public Result<GeneralSetting> updateGeneral(@RequestBody GeneralSettingRequest request) {
        GeneralSetting setting = new GeneralSetting(
            request.disallowUserRegistration(),
            request.disallowPasswordAuth(),
            request.forbidChangeUsername(),
            request.forbidChangeNickname());
        return Result.ok(instanceSettingService.upsertGeneral(setting));
    }

    /** 读取数据快照设置；仅管理员。 */
    @GetMapping("/persistence")
    public Result<PersistenceSetting> persistence() {
        return Result.ok(instanceSettingService.getPersistence());
    }

    /** 保存数据快照设置；仅管理员，服务端校验并规范化路径/周期。 */
    @PutMapping("/persistence")
    @RequireRole("ROLE_ADMIN")
    @OperationLog(module = "实例设置", action = "保存持久化设置")
    public Result<PersistenceSetting> updatePersistence(@RequestBody PersistenceSetting request) {
        return Result.ok(instanceSettingService.upsertPersistence(request));
    }

    /** 读取访问模式；匿名可读，用于前端判断是否允许匿名浏览公开资源。 */
    @GetMapping("/access")
    public Result<AccessSetting> access() {
        return Result.ok(instanceSettingService.getAccess());
    }

    /** 更新访问模式；仅管理员。 */
    @PutMapping("/access")
    @OperationLog(module = "实例设置", action = "保存访问策略")
    public Result<AccessSetting> updateAccess(@RequestBody AccessModeRequest request) {
        AccessSetting.Mode mode = AccessSetting.Mode.valueOf(
            request.mode().toUpperCase(java.util.Locale.ROOT));
        return Result.ok(instanceSettingService.upsertAccess(new AccessSetting(mode)));
    }

    // ---- 大模型配置（嵌入式模型 / 文本模型） ----

    /** 读取大模型配置；仅管理员。 */
    @GetMapping("/model")
    @RequireRole("ROLE_ADMIN")
    public Result<ModelConfig> model() {
        return Result.ok(instanceSettingService.getModel());
    }

    /** 保存大模型配置；仅管理员，服务端规范化地址/密钥/模型名。 */
    @PutMapping("/model")
    @RequireRole("ROLE_ADMIN")
    @OperationLog(module = "实例设置", action = "保存模型配置")
    public Result<ModelConfig> updateModel(@RequestBody ModelConfig request) {
        return Result.ok(instanceSettingService.upsertModel(request));
    }

    /**
     * 模型连通性测试；仅管理员。按请求指定类型真实调用模型，
     * 失败以 {@code success=false} 返回可读原因，不抛 500。
     */
    @PostMapping("/model/test")
    @RequireRole("ROLE_ADMIN")
    @OperationLog(module = "实例设置", action = "测试模型连通性")
    public Result<ModelTestVO> testModel(@RequestBody ModelTestRequest request) {
        ModelKind kind = ModelKind.from(request.kind());
        if (kind == null) {
            return Result.ok(ModelTestVO.fail("未知的模型类型：" + request.kind()));
        }
        try {
            if (kind == ModelKind.EMBEDDING) {
                modelClientProvider.testEmbedding();
                return Result.ok(ModelTestVO.ok("嵌入式模型连接成功"));
            }
            modelClientProvider.testText();
            return Result.ok(ModelTestVO.ok("文本模型连接成功"));
        } catch (IndexingException exception) {
            return Result.ok(ModelTestVO.fail(exception.getMessage()));
        }
    }

    // ---- 语音模型（TTS / STT） ----

    /** 读取完整可选 TTS 模型列表（含 apiKey）；仅管理员。 */
    @GetMapping("/tts-models")
    @RequireRole("ROLE_ADMIN")
    public Result<List<TtsModel>> ttsModels() {
        return Result.ok(instanceSettingService.getTtsModels());
    }

    /** 保存完整可选 TTS 模型列表；仅管理员。 */
    @PutMapping("/tts-models")
    @RequireRole("ROLE_ADMIN")
    @OperationLog(module = "实例设置", action = "保存语音合成模型")
    public Result<List<TtsModel>> updateTtsModels(@RequestBody List<TtsModel> models) {
        return Result.ok(instanceSettingService.upsertTtsModels(models));
    }

    /** 读取完整可选 STT 模型列表（含 apiKey）；仅管理员。 */
    @GetMapping("/stt-models")
    @RequireRole("ROLE_ADMIN")
    public Result<List<SttModel>> sttModels() {
        return Result.ok(instanceSettingService.getSttModels());
    }

    /** 保存完整可选 STT 模型列表；仅管理员。 */
    @PutMapping("/stt-models")
    @RequireRole("ROLE_ADMIN")
    @OperationLog(module = "实例设置", action = "保存语音识别模型")
    public Result<List<SttModel>> updateSttModels(@RequestBody List<SttModel> models) {
        return Result.ok(instanceSettingService.upsertSttModels(models));
    }

    /**
     * TTS 试听：按提交的配置合成一句固定文本，直接返回 MP3。
     * 允许测试尚未保存的配置，避免「先保存错配置再试听」。
     */
    @PostMapping(value = "/tts/test", produces = "audio/mpeg")
    @RequireRole("ROLE_ADMIN")
    public ResponseEntity<byte[]> testTts(@RequestBody TtsModel model) {
        try {
            byte[] audio = modelClientProvider.synthesizeSpeech(model, TTS_TEST_TEXT);
            return ResponseEntity.ok()
                .contentType(MediaType.valueOf("audio/mpeg"))
                .body(audio);
        } catch (IndexingException exception) {
            throw new BusinessException(ResultCode.BAD_REQUEST, exception.getMessage());
        }
    }

    private static final String TTS_TEST_TEXT = "你好，这是一条语音合成测试。";

    /** 简单请求体。 */
    public record InstanceSettingRequest(String value, String description) {
    }

    public record GeneralSettingRequest(boolean disallowUserRegistration,
        boolean disallowPasswordAuth,
        boolean forbidChangeUsername,
        boolean forbidChangeNickname) {
    }

    public record AccessModeRequest(String mode) {
    }

    public record ModelTestRequest(String kind) {
    }

    /** 待测模型类型。 */
    enum ModelKind {
        EMBEDDING,
        TEXT;

        static ModelKind from(String value) {
            if (value == null) {
                return null;
            }
            try {
                return valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException exception) {
                return null;
            }
        }
    }
}
