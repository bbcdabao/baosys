/**
 * BaoSys 的跨端共享安全契约与基础能力。
 *
 * <p>仅保留网关（WebFlux）与资源服务（MVC）共同依赖的 JWT 校验、密钥加载、令牌签发、
 * 权限转换、共享 Cookie 常量和公开路径配置基类；网关与资源服务各自专属的安全配置和运行能力
 * 分别归属 {@code baosys-common-gateway} 与 {@code baosys-common-resource}。</p>
 */
package baosys.common.security;
