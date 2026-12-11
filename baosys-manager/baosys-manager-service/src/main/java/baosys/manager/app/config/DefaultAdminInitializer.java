package baosys.manager.app.config;

import baosys.manager.api.module.payloads.UserCreateRequest;
import baosys.manager.infra.database.converter.PermissionPersistenceConverter;
import baosys.manager.infra.database.entity.PermissionChangeAuditEntity;
import baosys.manager.infra.database.entity.UserInfoEntity;
import baosys.manager.infra.database.mapper.PermissionChangeAuditMapper;
import baosys.manager.infra.database.mapper.UserInfoMapper;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

@Component
@ConditionalOnProperty(prefix = "auth", name = "default-admin-enabled", havingValue = "true")
public class DefaultAdminInitializer implements ApplicationRunner {

    private static final Logger LOGGER = LoggerFactory.getLogger(DefaultAdminInitializer.class);

    private final UserInfoMapper userMapper;
    private final PermissionChangeAuditMapper permissionChangeAuditMapper;
    private final PasswordEncoder passwordEncoder;
    private final AuthProperties properties;
    private final SystemCatalog catalog;
    private final TransactionOperations transactions;

    @Autowired
    public DefaultAdminInitializer(
        UserInfoMapper userMapper,
        PermissionChangeAuditMapper permissionChangeAuditMapper,
        PasswordEncoder passwordEncoder,
        AuthProperties properties,
        SystemCatalog catalog,
        PlatformTransactionManager transactionManager
    ) {
        this(
            userMapper,
            permissionChangeAuditMapper,
            passwordEncoder,
            properties,
            catalog,
            new TransactionTemplate(transactionManager)
        );
    }

    public DefaultAdminInitializer(
        UserInfoMapper userMapper,
        PermissionChangeAuditMapper permissionChangeAuditMapper,
        PasswordEncoder passwordEncoder,
        AuthProperties properties,
        SystemCatalog catalog
    ) {
        this(
            userMapper,
            permissionChangeAuditMapper,
            passwordEncoder,
            properties,
            catalog,
            TransactionOperations.withoutTransaction()
        );
    }

    DefaultAdminInitializer(
        UserInfoMapper userMapper,
        PermissionChangeAuditMapper permissionChangeAuditMapper,
        PasswordEncoder passwordEncoder,
        AuthProperties properties,
        SystemCatalog catalog,
        TransactionOperations transactions
    ) {
        this.catalog = catalog;
        this.userMapper = userMapper;
        this.permissionChangeAuditMapper = permissionChangeAuditMapper;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
        this.transactions = transactions;
    }

    @Override
    public void run(ApplicationArguments args) {
        String username = requireUsername(properties.getDefaultAdminUsername());
        String password = requirePassword(properties.getDefaultAdminPassword());
        if (userMapper.existsByUserName(username)) {
            return;
        }

        String permissions = PermissionPersistenceConverter.encode(catalog.grantsFor("MGR"));
        String passwordHash = passwordEncoder.encode(password);

        try {
            transactions.executeWithoutResult(status -> {
                if (userMapper.existsByUserName(username)) {
                    return;
                }
                UserInfoEntity admin = new UserInfoEntity();
                admin.setUserName(username);
                admin.setUserPass(passwordHash);
                admin.setUserPermissions(permissions);
                admin.setDefaultSystemType("MGR");
                admin.setEnabled(true);
                userMapper.insert(admin);

                PermissionChangeAuditEntity audit = new PermissionChangeAuditEntity();
                audit.setOperatorUserId(admin.getId());
                audit.setTargetUserId(admin.getId());
                audit.setBeforePermissions("");
                audit.setAfterPermissions(permissions);
                audit.setBeforeEnabled(false);
                audit.setAfterEnabled(true);
                audit.setTraceId("bootstrap-default-admin");
                audit.setOccurredAt(OffsetDateTime.now(ZoneOffset.UTC));
                permissionChangeAuditMapper.insert(audit);
                LOGGER.info(
                    "module=auth action=initialize-admin userId={} username={} result=created",
                    admin.getId(),
                    username
                );
            });
        } catch (DuplicateKeyException exception) {
            LOGGER.warn(
                "module=auth action=initialize-admin username={} result=skipped reason=duplicate-key",
                username,
                exception
            );
        }
    }

    private static String requireUsername(String username) {
        if (!StringUtils.hasText(username)) {
            throw new IllegalStateException(
                "DEFAULT_ADMIN_USERNAME is required when default admin initialization is enabled"
            );
        }
        return username.trim();
    }

    private static String requirePassword(String password) {
        if (password == null || password.length() < 12) {
            throw new IllegalStateException(
                "DEFAULT_ADMIN_PASSWORD must contain at least 12 characters"
            );
        }
        if (
            password.getBytes(StandardCharsets.UTF_8).length >
            UserCreateRequest.MAX_PASSWORD_UTF8_BYTES
        ) {
            throw new IllegalStateException(
                "DEFAULT_ADMIN_PASSWORD must not exceed 72 UTF-8 bytes"
            );
        }
        return password;
    }
}
