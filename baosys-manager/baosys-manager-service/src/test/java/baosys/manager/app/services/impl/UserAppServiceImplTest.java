package baosys.manager.app.services.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.springframework.security.crypto.password.PasswordEncoder;
import baosys.manager.api.module.payloads.UserCreateRequest;
import baosys.manager.api.module.payloads.UserUpdateRequest;
import baosys.manager.api.module.responses.UserResponse;
import baosys.manager.app.error.BusinessException;
import baosys.manager.infra.database.entity.PermissionChangeAuditEntity;
import baosys.manager.infra.database.entity.UserInfoEntity;
import baosys.manager.infra.database.mapper.PermissionChangeAuditMapper;
import baosys.manager.infra.database.mapper.UserInfoMapper;
import baosys.manager.infra.database.mapper.UserLoginMapper;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

class UserAppServiceImplTest {

    private final UserInfoMapper userMapper = mock(UserInfoMapper.class);
    private final UserLoginMapper loginMapper = mock(UserLoginMapper.class);
    private final PermissionChangeAuditMapper auditMapper = mock(PermissionChangeAuditMapper.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final TransactionOperations transactions = spy(TransactionOperations.withoutTransaction());
    private final UserAppServiceImpl userAppService = new UserAppServiceImpl(
        userMapper,
        loginMapper,
        auditMapper,
        passwordEncoder,
        baosys.manager.app.config.CatalogFixture.load(),
        transactions
    );

    @Test
    void shouldValidateNameLengthOnCreateRequest() {
        try (var factory = jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (String name : new String[] { "a".repeat(32), "名".repeat(32), "a".repeat(33) }) {
                var create = new baosys.manager.api.module.payloads.UserCreateRequest(
                    name, "password123", Set.of("MGR"), true, "MGR"
                );
                assertThat(validator.validate(create).isEmpty()).isEqualTo(name.length() <= 32);
            }
        }
    }

    @Test
    void shouldRejectUsernamesLongerThanThirtyTwoCharactersOnCreate() {
        assertThatThrownBy(() -> userAppService.create(
            new UserCreateRequest("a".repeat(33), "secure123", Set.of("MGR"), true, "MGR"), 9001L
        )).isInstanceOf(BusinessException.class).hasMessageContaining("32 个字符");
    }

    @Test
    void shouldAcceptThirtyTwoCharacterUsernameOnCreate() {
        when(passwordEncoder.encode("secure123")).thenReturn("encoded");
        when(userMapper.insert(any(UserInfoEntity.class))).thenAnswer(invocation -> {
            invocation.<UserInfoEntity>getArgument(0).setId(2001L);
            return 1;
        });
        var created = userAppService.create(
            new UserCreateRequest("a".repeat(32), "secure123", Set.of("MGR"), true, "MGR"), 9001L
        );
        assertThat(created.name()).isEqualTo("a".repeat(32));
    }

    @Test
    void shouldLoadFlatPermissionsFromPersistedUser() {
        UserInfoEntity user = new UserInfoEntity();
        user.setId(1001L);
        user.setUserName("manager");
        user.setUserPermissions("MGR:user:list,MGR");
        when(userMapper.findById(1001L)).thenReturn(Optional.of(user));

        var currentUser = userAppService.currentUser(1001L);

        assertThat(currentUser.userId()).isEqualTo(1001L);
        assertThat(currentUser.permissions()).containsExactly("MGR", "MGR:user:list");
    }

    @Test
    void shouldAllowManagerEntryWithoutApiPermissions() {
        UserInfoEntity user = user("MGR", "");
        when(userMapper.findByIdForUpdate(1001L)).thenReturn(Optional.of(user));

        var updated = userAppService.update(
            new UserUpdateRequest(1001L, "", Set.of("MGR"), true, "MGR"),
            9001L
        );

        assertThat(updated.name()).isEqualTo("test-user");
        assertThat(updated.permissions()).containsExactly("MGR");
        assertThat(user.getUserPermissions()).isEqualTo("MGR");
    }

    @Test
    void shouldRejectApiPermissionWithoutItsSystemEntry() {
        UserInfoEntity user = user("MGR", "MGR:user:list");
        when(userMapper.findByIdForUpdate(1001L)).thenReturn(Optional.of(user));

        assertThatThrownBy(() ->
            userAppService.update(
                new UserUpdateRequest(1001L, "", Set.of("MGR:user:list"), true, "MGR"),
                9001L
            )
        )
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("权限配置错误");
    }

    @Test
    void shouldRevokeSessionsAndAuditPermissionChange() {
        UserInfoEntity user = user("MGR", "MGR:user:list");
        when(userMapper.findByIdForUpdate(1001L)).thenReturn(Optional.of(user));

        userAppService.update(
            new UserUpdateRequest(
                1001L,
                "",
                Set.of("MGR", "MGR:user:update"),
                true,
                "MGR"
            ),
            9001L
        );

        verify(loginMapper).deleteByUserId(1001L);
        ArgumentCaptor<PermissionChangeAuditEntity> captor = ArgumentCaptor.forClass(
            PermissionChangeAuditEntity.class
        );
        verify(auditMapper).insert(captor.capture());
        assertThat(captor.getValue().getOperatorUserId()).isEqualTo(9001L);
        assertThat(captor.getValue().getTargetUserId()).isEqualTo(1001L);
        assertThat(captor.getValue().getBeforePermissions()).isEqualTo("MGR,MGR:user:list");
        assertThat(captor.getValue().getAfterPermissions()).isEqualTo("MGR,MGR:user:update");
        assertThat(captor.getValue().getTraceId()).isNotBlank();
        assertThat(captor.getValue().getOccurredAt()).isNotNull();
    }

    @Test
    void shouldRevokeSessionsAndAuditWhenAccountIsDisabled() {
        UserInfoEntity user = user("MGR", "MGR:user:list");
        when(userMapper.findByIdForUpdate(1001L)).thenReturn(Optional.of(user));

        userAppService.update(
            new UserUpdateRequest(1001L, "", Set.of("MGR", "MGR:user:list"), false, "MGR"),
            9001L
        );

        verify(loginMapper).deleteByUserId(1001L);
        ArgumentCaptor<PermissionChangeAuditEntity> captor = ArgumentCaptor.forClass(
            PermissionChangeAuditEntity.class
        );
        verify(auditMapper).insert(captor.capture());
        assertThat(captor.getValue().isBeforeEnabled()).isTrue();
        assertThat(captor.getValue().isAfterEnabled()).isFalse();
    }

    @Test
    void shouldKeepSessionsAndUserNameWhenAuthorizationDoesNotChange() {
        UserInfoEntity user = user("MGR", "MGR:user:list");
        when(userMapper.findByIdForUpdate(1001L)).thenReturn(Optional.of(user));

        var updated = userAppService.update(
            new UserUpdateRequest(1001L, "", Set.of("MGR", "MGR:user:list"), true, "MGR"),
            9001L
        );

        assertThat(updated.name()).isEqualTo("test-user");
        verify(loginMapper, never()).deleteByUserId(1001L);
        verify(auditMapper, never()).insert(
            org.mockito.ArgumentMatchers.any(PermissionChangeAuditEntity.class)
        );
    }

    @Test
    void shouldPreserveDisabledStateWhenUpdateOmitsEnabled() {
        UserInfoEntity user = user("MGR", "MGR:user:list");
        user.setEnabled(false);
        when(userMapper.findByIdForUpdate(1001L)).thenReturn(Optional.of(user));
        var result = userAppService.update(
            new UserUpdateRequest(1001L, "", Set.of("MGR", "MGR:user:list"), null, "MGR"),
            9001L
        );
        assertThat(result.name()).isEqualTo("test-user");
        assertThat(result.enabled()).isFalse();
        verify(loginMapper, never()).deleteByUserId(1001L);
    }

    @Test
    void shouldRevokeSessionsAfterPasswordChange() {
        UserInfoEntity user = user("MGR", "MGR:user:list");
        when(userMapper.findByIdForUpdate(1001L)).thenReturn(Optional.of(user));
        when(passwordEncoder.encode("new-password")).thenReturn("encoded");
        userAppService.update(
            new UserUpdateRequest(
                1001L,
                "new-password",
                Set.of("MGR", "MGR:user:list"),
                true,
                "MGR"
            ),
            9001L
        );
        verify(loginMapper).deleteByUserId(1001L);
        assertThat(user.getUserPass()).isEqualTo("encoded");
        var order = inOrder(passwordEncoder, transactions, userMapper);
        order.verify(passwordEncoder).encode("new-password");
        order.verify(transactions).execute(org.mockito.ArgumentMatchers.<TransactionCallback<UserResponse>>any());
        order.verify(userMapper).findByIdForUpdate(1001L);
    }

    @Test
    void shouldHashPasswordBeforeOpeningTransactionOnCreate() {
        when(passwordEncoder.encode("secure123")).thenReturn("encoded");
        when(userMapper.insert(any(UserInfoEntity.class))).thenAnswer(invocation -> {
            invocation.<UserInfoEntity>getArgument(0).setId(2001L);
            return 1;
        });

        var created = userAppService.create(
            new UserCreateRequest("alice", "secure123", Set.of("MGR"), true, "MGR"),
            9001L
        );

        assertThat(created.id()).isEqualTo(2001L);
        var order = inOrder(passwordEncoder, transactions, userMapper);
        order.verify(passwordEncoder).encode("secure123");
        order.verify(transactions).execute(org.mockito.ArgumentMatchers.<TransactionCallback<UserResponse>>any());
        order.verify(userMapper).insert(any(UserInfoEntity.class));
    }

    @Test
    void shouldTranslateDuplicateKeyOnCreateToUserConflict() {
        when(passwordEncoder.encode("secure123")).thenReturn("encoded");
        when(userMapper.insert(any(UserInfoEntity.class)))
            .thenThrow(new org.springframework.dao.DuplicateKeyException("uk_user_info_user_name"));

        assertThatThrownBy(() ->
            userAppService.create(
                new UserCreateRequest("alice", "secure123", Set.of("MGR"), true, "MGR"),
                9001L
            )
        )
            .isInstanceOf(BusinessException.class)
            .satisfies(ex -> {
                BusinessException business = (BusinessException) ex;
                assertThat(business.getCode()).isEqualTo("USER_409_001");
                assertThat(business.getStatus()).isEqualTo(org.springframework.http.HttpStatus.CONFLICT);
            })
            .hasMessage("账户名称已存在");
    }

    @Test
    void shouldEnforcePasswordUtf8ByteBoundariesWithRealBcryptOnCreateUpdateAndAdminBootstrap() {
        var bcrypt = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(4);
        var realService = new UserAppServiceImpl(
            userMapper,
            loginMapper,
            auditMapper,
            bcrypt,
            baosys.manager.app.config.CatalogFixture.load(),
            transactions
        );
        UserInfoEntity existing = user("MGR", "MGR:user:list");
        when(userMapper.findByIdForUpdate(1001L)).thenReturn(Optional.of(existing));
        when(userMapper.insert(any(UserInfoEntity.class))).thenAnswer(invocation -> {
            invocation.<UserInfoEntity>getArgument(0).setId(2002L);
            return 1;
        });

        for (String validPassword : java.util.List.of("a".repeat(72), "密".repeat(24))) {
            realService.create(
                new UserCreateRequest("validuser", validPassword, Set.of("MGR"), true, "MGR"),
                9001L
            );
            realService.update(
                new UserUpdateRequest(1001L, validPassword, Set.of("MGR"), true, "MGR"),
                9001L
            );
            assertThat(bcrypt.matches(validPassword, existing.getUserPass())).isTrue();
            assertThat(bcrypt.matches("x" + validPassword.substring(1), existing.getUserPass())).isFalse();
            assertThat(bcrypt.matches("z".repeat(73), existing.getUserPass())).isFalse();
        }
        assertThatThrownBy(() -> bcrypt.encode("a".repeat(73)))
            .isInstanceOf(IllegalArgumentException.class);

        for (String invalidPassword : java.util.List.of(
            "1234567",
            "a".repeat(73),
            "密".repeat(25),
            "a".repeat(71) + "é"
        )) {
            assertThatThrownBy(() ->
                realService.create(
                    new UserCreateRequest("baduser", invalidPassword, Set.of("MGR"), true, "MGR"),
                    9001L
                )
            )
                .as("create password bytes=%d", invalidPassword.getBytes(java.nio.charset.StandardCharsets.UTF_8).length)
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo("USER_400_003"))
                .hasMessageContaining("72 个 UTF-8 字节");

            assertThatThrownBy(() ->
                realService.update(
                    new UserUpdateRequest(1001L, invalidPassword, Set.of("MGR"), true, "MGR"),
                    9001L
                )
            )
                .as("update password bytes=%d", invalidPassword.getBytes(java.nio.charset.StandardCharsets.UTF_8).length)
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo("USER_400_003"))
                .hasMessageContaining("72 个 UTF-8 字节");
        }

        var props = new baosys.manager.app.config.AuthProperties();
        props.setDefaultAdminUsername("bootadmin");
        var initializer = new baosys.manager.app.config.DefaultAdminInitializer(
            userMapper,
            auditMapper,
            bcrypt,
            props,
            baosys.manager.app.config.CatalogFixture.load()
        );
        for (String tooLongAdmin : java.util.List.of("A".repeat(73), "密".repeat(25))) {
            props.setDefaultAdminPassword(tooLongAdmin);
            assertThatThrownBy(() -> initializer.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("72 UTF-8 bytes");
        }
        props.setDefaultAdminPassword("密".repeat(24));
        when(userMapper.existsByUserName("bootadmin")).thenReturn(false);
        initializer.run(null);
    }

    @Test
    void shouldTreatBlankSystemTypeFilterAsUnfilteredInList() {
        var emptyPage = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<UserInfoEntity>(
            1,
            20
        );
        emptyPage.setRecords(java.util.List.of());
        emptyPage.setTotal(0);
        when(userMapper.selectPageByName("alice", null, 0, 20)).thenReturn(emptyPage);
        when(loginMapper.selectActiveUserIds(any(), any())).thenReturn(Set.of());

        var result = userAppService.list("alice", "   ", 0, 20);

        assertThat(result.items()).isEmpty();
        verify(userMapper).selectPageByName("alice", null, 0, 20);
    }

    @Test
    void shouldDeleteSessionsAndRetainDeletionAudit() {
        UserInfoEntity user = user("MGR", "MGR:user:list");
        when(userMapper.findByIdForUpdate(1001L)).thenReturn(Optional.of(user));
        userAppService.delete(1001L, 9001L);
        verify(loginMapper).deleteByUserId(1001L);
        verify(userMapper).deleteById(1001L);
        ArgumentCaptor<PermissionChangeAuditEntity> audit = ArgumentCaptor.forClass(
            PermissionChangeAuditEntity.class
        );
        verify(auditMapper).insert(audit.capture());
        assertThat(audit.getValue().getBeforePermissions()).isEqualTo("MGR,MGR:user:list");
        assertThat(audit.getValue().getAfterPermissions()).isEmpty();
        assertThat(audit.getValue().isAfterEnabled()).isFalse();
    }

    private static UserInfoEntity user(String systemType, String permissions) {
        UserInfoEntity user = new UserInfoEntity();
        user.setId(1001L);
        user.setUserName("test-user");
        user.setUserPermissions(systemType + (permissions.isEmpty() ? "" : "," + permissions));
        user.setEnabled(true);
        return user;
    }

    private static UserInfoEntity userWithId(long id, String name, String permissions) {
        UserInfoEntity user = user("MGR", permissions);
        user.setId(id);
        user.setUserName(name);
        return user;
    }
}
