/**
 * BaoSys 的跨端共享安全契约与基础能力。
 *
 * <p>集中维护全平台共享的安全基础设施（不耦合 Servlet 或 WebFlux）：包含公开路径配置抽象基类、
 * 令牌 Cookie 名称约定，以及面向认证中心签发与网关/资源服务验签的令牌契约、密钥加载、
 * 校验器工厂与权限转换器工厂。网关与资源服务各自专属的运行时安全配置分别归属
 * {@code baosys-common-gateway} 与 {@code baosys-common-resource}。</p>
 */
package baosys.common.security;
