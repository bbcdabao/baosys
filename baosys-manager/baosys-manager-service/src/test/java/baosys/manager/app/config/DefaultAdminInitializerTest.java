package baosys.manager.app.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import baosys.manager.infra.database.entity.PermissionChangeAuditEntity;
import baosys.manager.infra.database.entity.UserInfoEntity;
import baosys.manager.infra.database.mapper.PermissionChangeAuditMapper;
import baosys.manager.infra.database.mapper.UserInfoMapper;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;

class DefaultAdminInitializerTest {

    private final UserInfoMapper userMapper = mock(UserInfoMapper.class);
    private final PermissionChangeAuditMapper auditMapper = mock(PermissionChangeAuditMapper.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);

    @Test
    void logsAndContinuesWhenConcurrentStartupTriggersDuplicateKey() {
        AuthProperties properties = new AuthProperties();
        properties.setDefaultAdminUsername("admin");
        properties.setDefaultAdminPassword("Admin1234567");
        when(userMapper.existsByUserName("admin")).thenReturn(false);
        when(passwordEncoder.encode("Admin1234567")).thenReturn("encoded");
        when(userMapper.insert(any(UserInfoEntity.class)))
            .thenThrow(new DuplicateKeyException("uk_user_info_user_name"));

        var initializer = new DefaultAdminInitializer(
            userMapper,
            auditMapper,
            passwordEncoder,
            properties,
            CatalogFixture.load()
        );

        assertThatCode(() -> initializer.run(null)).doesNotThrowAnyException();
        verify(auditMapper, never()).insert(any(PermissionChangeAuditEntity.class));
    }

    @Test
    void skipsWhenDefaultAdminAlreadyExists() {
        AuthProperties properties = new AuthProperties();
        properties.setDefaultAdminUsername("admin");
        properties.setDefaultAdminPassword("Admin1234567");
        when(userMapper.existsByUserName("admin")).thenReturn(true);

        var initializer = new DefaultAdminInitializer(
            userMapper,
            auditMapper,
            passwordEncoder,
            properties,
            CatalogFixture.load()
        );

        initializer.run(null);
        verify(passwordEncoder, never()).encode(any());
        verify(userMapper, never()).insert(any(UserInfoEntity.class));
        verify(auditMapper, never()).insert(any(PermissionChangeAuditEntity.class));
    }
}
