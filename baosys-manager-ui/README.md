# Manager UI 路由

公共目录、命名、权限、错误处理、国际化、主题及验证规则见 [前端公共开发规范](../docs/frontend-conventions.md)。本文件补充项目特有约定。

前端使用 Vue Router Hash 模式，部署基址仍为 `/baosys-manager/`：

- 登录：`/baosys-manager/#/login`
- 退出：`/baosys-manager/#/sign-out`
- 用户管理：`/baosys-manager/#/users-management`
- 可访问系统：`/baosys-manager/#/authorized-systems`

路由查询参数位于 Hash 内，例如 `#/login?redirect_url=<编码后的完整返回地址>`。
Manager 默认使用浏览器当前 Origin 加 Vite base，生产构建也不绑定 localhost；同一份产物可在相同路径下更换部署主机。
需要覆盖时，在构建前设置 `VITE_MANAGER_UI_BASE_URL`，值为不含查询和 Hash、以 `/` 结尾的 Manager 应用基址。构建完成后仅修改后端环境变量不会改变此覆盖值；其他子系统仍须显式指定 Manager 基址，且与当前页面同主机、同协议（允许端口不同）。

登录/退出跳转只根据当前目标页面去重，不保留跨 Hash 导航的标记；登录回跳后可继续退出，浏览器后退后也可再次进入登录。完整返回地址由 `URLSearchParams` 编码到 Hash 内，登录页继续交由服务端校验。
认证失效进入同一 Manager 时，App 将现有 Router 的导航作为回调传入；跳转工具不直接依赖 Router 实例，跨应用地址仍通过浏览器导航。

受保护的路由由 `AdminLayout` 统一承接身份恢复和权限检查：仅确认用户与目录快照后挂载业务页，初次恢复失败仍保留目标地址并显示重试入口。回到标签页时重新复核；期间旧身份只用于页头展示，业务页及抽屉卸载，成功后按当前身份重建，未保存编辑需重新开始。403、网络故障和 503 可重试，确认失效后才登录；同源账户变更及跨端口 Cookie 变化均会使旧请求结果失效。

用户与会话列表使用 `useLatestRequest` 协调结果、错误和 loading，旧筛选或已销毁页面的响应不再写回。接口与目录类型分别位于 `src/api/system.ts`、`src/types/system.ts`，目录展示不自行更新认证快照。

应用启动时会将旧 History 地址转换为 Hash 地址，并保留查询参数及锚点，
以兼容历史登录/退出地址及旧书签。服务端新生成的入口已统一使用 Hash 地址。
这些旧地址仍需要 Web 服务现有的 SPA 回退支持；新 Hash 地址只请求应用入口。
为了继续支持旧书签和历史外部链接，保留现有 Web 服务的 SPA 回退。

验证：`npm run format:check`、`npm run build`、`npm run test:browser`。
格式化：`npm run format`（会修改文件）。

浏览器回归包含生产构建导航测试：同一默认构建物在两个测试 Origin 下登录/退出，另建一份显式地址配置的产物验证覆盖。临时产物位于仓库 `.run/manager-navigation/`；浏览器加载真实构建物，API 使用测试替身，不代表生产代理或后端联调通过。
