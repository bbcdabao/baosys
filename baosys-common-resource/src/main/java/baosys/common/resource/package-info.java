/**
 * BaoSys Servlet / Spring MVC 资源服务公共基础设施。
 *
 * <p>提供资源服务安全装配（JWT 验签、方法级鉴权、统一 401/403 响应）、Servlet 请求追踪、
 * 统一异常出口及有界 MVC 异步执行器；不依赖任何 WebFlux 或网关组件。</p>
 */
package baosys.common.resource;
