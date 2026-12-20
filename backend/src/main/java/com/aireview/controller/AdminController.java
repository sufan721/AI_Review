// 权限管理--后端：成员、角色和管理员权限接口。
package com.aireview.controller;

import com.aireview.common.Result;
import com.aireview.dto.AdminUserVO;
import com.aireview.entity.User;
import com.aireview.logging.OperationLog;
import com.aireview.mapper.UserMapper;
import com.aireview.security.RequireRole;
import com.aireview.service.AdminUserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理员用户管理接口：列出用户、授予/撤销 ADMIN、改状态、删号、重置密码、改用户名。
 * 全部需要 ROLE_ADMIN；写操作带「初始管理员保护」与「最后一个活跃 admin 保护」。
 */
@RestController
@RequestMapping("/api/admin")
public class AdminController {
    private final UserMapper userMapper;
    private final AdminUserService adminUserService;

    public AdminController(UserMapper userMapper, AdminUserService adminUserService) {
        this.userMapper = userMapper;
        this.adminUserService = adminUserService;
    }

    @GetMapping("/users")
    @RequireRole("ROLE_ADMIN")
    public Result<List<AdminUserVO>> users() {
        // 初始管理员只算一次，避免每行一次查询；无 admin 时为 null
        Long initialAdminId = userMapper.selectInitialAdminId();
        List<AdminUserVO> users = userMapper.selectList(null).stream()
            .map(u -> toVO(u, userMapper.selectRoleCodes(u.getId()), initialAdminId))
            .toList();
        return Result.ok(users);
    }

    @PostMapping("/users")
    @RequireRole("ROLE_ADMIN")
    @OperationLog(module = "成员管理", action = "新增成员")
    public Result<AdminUserVO> createUser(@Valid @RequestBody AdminCreateUserRequest request) {
        Long id = adminUserService.createUser(request.username(), request.password());
        return Result.ok(toVO(userMapper.selectById(id), userMapper.selectRoleCodes(id),
            userMapper.selectInitialAdminId()));
    }

    @PostMapping("/users/{id}/roles/admin")
    @RequireRole("ROLE_ADMIN")
    @OperationLog(module = "成员管理", action = "设为管理员")
    public Result<Void> grantAdmin(@PathVariable Long id) {
        adminUserService.grantAdmin(id);
        return Result.ok(null);
    }

    @DeleteMapping("/users/{id}/roles/admin")
    @RequireRole("ROLE_ADMIN")
    @OperationLog(module = "成员管理", action = "取消管理员")
    public Result<Void> revokeAdmin(@PathVariable Long id) {
        adminUserService.revokeAdmin(id);
        return Result.ok(null);
    }

    @PutMapping("/users/{id}/status")
    @RequireRole("ROLE_ADMIN")
    @OperationLog(module = "成员管理", action = "启用/禁用成员")
    public Result<Void> updateStatus(@PathVariable Long id,
        @RequestParam int status) {
        adminUserService.updateStatus(id, status);
        return Result.ok(null);
    }

    @DeleteMapping("/users/{id}")
    @RequireRole("ROLE_ADMIN")
    @OperationLog(module = "成员管理", action = "删除成员")
    public Result<Void> deleteUser(@PathVariable Long id) {
        adminUserService.deleteUser(id);
        return Result.ok(null);
    }

    /** 管理员重置用户密码（不校验旧密码）。 */
    @PutMapping("/users/{id}/password")
    @RequireRole("ROLE_ADMIN")
    @OperationLog(module = "成员管理", action = "重置成员密码")
    public Result<Void> changePassword(@PathVariable Long id,
        @Valid @RequestBody AdminChangePasswordRequest request) {
        adminUserService.changePassword(id, request.newPassword());
        return Result.ok(null);
    }

    /** 管理员修改用户登录用户名。 */
    @PutMapping("/users/{id}/username")
    @RequireRole("ROLE_ADMIN")
    @OperationLog(module = "成员管理", action = "修改成员用户名")
    public Result<Void> changeUsername(@PathVariable Long id,
        @Valid @RequestBody AdminChangeUsernameRequest request) {
        adminUserService.changeUsername(id, request.newUsername());
        return Result.ok(null);
    }

    private static AdminUserVO toVO(User user, List<String> roles, Long initialAdminId) {
        boolean initialAdmin = initialAdminId != null && initialAdminId.equals(user.getId());
        return new AdminUserVO(user.getId(), user.getUsername(), user.getNickname(),
            user.getStatus(), roles == null ? List.of() : roles, initialAdmin);
    }

    public record AdminCreateUserRequest(
        @NotBlank @Size(min = 3, max = 32, message = "用户名长度需在 3-32 之间") String username,
        @NotBlank @Size(min = 6, max = 64, message = "密码长度需在 6-64 之间") String password) {
    }

    public record AdminChangePasswordRequest(
        @NotBlank @Size(min = 6, max = 64, message = "密码长度需在 6-64 之间") String newPassword) {
    }

    public record AdminChangeUsernameRequest(
        @NotBlank @Size(min = 3, max = 32, message = "用户名长度需在 3-32 之间") String newUsername) {
    }
}
