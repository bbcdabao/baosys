package baosys.manager.app.controllers;

import baosys.common.api.ApiResponse;
import baosys.common.api.PageResponse;
import baosys.manager.api.module.contract.UserApi;
import baosys.manager.api.module.responses.CurrentUserResponse;
import baosys.manager.api.module.responses.LoginClientResponse;
import baosys.manager.api.module.payloads.UserCreateRequest;
import baosys.manager.api.module.responses.UserResponse;
import baosys.manager.api.module.payloads.UserUpdateRequest;
import baosys.common.web.TraceIds;
import baosys.manager.app.error.BusinessException;
import baosys.manager.app.services.UserAppService;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(UserApi.PREFIX)
public class UserController implements UserApi {

    private final UserAppService userAppService;

    public UserController(UserAppService userAppService) {
        this.userAppService = userAppService;
    }

    @Override
    public ApiResponse<CurrentUserResponse> currentUser() {
        return ApiResponse.success(
            userAppService.currentUser(currentUserId()),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('MGR:user:list')")
    public ApiResponse<PageResponse<UserResponse>> list(
        String name,
        String systemType,
        int page,
        int size
    ) {
        return ApiResponse.success(
            userAppService.list(name, systemType, page, size),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('MGR:user:add')")
    public ApiResponse<UserResponse> create(UserCreateRequest request) {
        return ApiResponse.success(
            userAppService.create(request, currentUserId()),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('MGR:user:update')")
    public ApiResponse<UserResponse> update(UserUpdateRequest request) {
        return ApiResponse.success(
            userAppService.update(request, currentUserId()),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('MGR:user:delete')")
    public ApiResponse<Void> delete(long id) {
        userAppService.delete(id, currentUserId());
        return ApiResponse.success(null, TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('MGR:user:session:list')")
    public ApiResponse<List<LoginClientResponse>> loginClients(long id) {
        return ApiResponse.success(userAppService.loginClients(id), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('MGR:user:session:kick')")
    public ApiResponse<Void> kickClient(long id, long loginId) {
        userAppService.kickClient(id, loginId);
        return ApiResponse.success(null, TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('MGR:user:session:kick')")
    public ApiResponse<Void> kickAllClients(long id) {
        userAppService.kickAllClients(id);
        return ApiResponse.success(null, TraceIds.current());
    }

    private long currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            throw unauthorized();
        }
        try {
            return userAppService.userIdForLogin(Long.parseLong(authentication.getName()));
        } catch (NullPointerException | NumberFormatException exception) {
            throw unauthorized();
        }
    }

    private static BusinessException unauthorized() {
        return new BusinessException(
            "AUTH_401_001",
            HttpStatus.UNAUTHORIZED,
            "登录状态缺失或已过期"
        );
    }
}
