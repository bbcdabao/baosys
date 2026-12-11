package baosys.common.gateway.security;

import org.springframework.context.annotation.DeferredImportSelector;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.type.AnnotationMetadata;

/**
 * 配置网关安全相关的延迟导入选择器，使应用自定义解码器与安全过滤链优先生效。
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class GatewaySecurityImportSelector implements DeferredImportSelector {

    @Override
    public String[] selectImports(AnnotationMetadata metadata) {
        return new String[] { GatewaySecurityConfiguration.class.getName() };
    }
}
