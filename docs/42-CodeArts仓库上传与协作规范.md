# 42 · CodeArts 仓库上传与协作规范

> 本文说明如何把本项目推送到华为云 CodeArts Repo，以及参赛期间的 Git 协作规范。
> 认证方式依据华为云官方文档整理（见文末「参考」）。

---

## 一、前提：仓库已在 CodeArts 创建

在 CodeArts Repo 新建**普通仓库**时，务必：

- ✅ 仓库类型：普通仓库
- ❌ **不要**勾选「允许生成 README 文件」
- ❌ **不要**勾选「选择 .gitignore」

原因：若远程仓库已自动生成 README / .gitignore，首次 `git push` 会因历史不一致被拒绝
（non-fast-forward）。若已生成，可先 `git pull --rebase origin master` 再推送。

## 二、获取克隆地址（必须从控制台复制）

1. 进入仓库首页；
2. 点击右上角「克隆/下载」；
3. 选择「用 HTTPS 克隆」，复制形如：
   `https://codehub-cn-north-4.devcloud.huaweicloud.com/{项目ID}/{仓库ID}.git`

> ⚠️ 克隆地址**只能从控制台复制**，不要凭 URL 猜测。

## 三、认证方式（二选一）

### 方式 A：HTTPS 密码
- 用户名：`租户名/IAM用户名`（主账号可只填账号名）
- 密码：在「个人设置 > 代码托管 > HTTPS密码」中自行设置

### 方式 B：访问令牌 Token（推荐，可单独失效、可随时吊销）
- 用户名：`private-token`
- 密码：在「个人设置 > 代码托管 > 访问令牌」新建的 Token（关闭弹窗后不再显示）

嵌入地址示例：
```
git clone https://private-token:<你的Token>@<克隆域名>/<项目ID>/<仓库ID>.git
```

> 安全提示：Token 等同于密码，**不要**写进任何文件或提交到仓库；
> 建议使用 Windows 凭据管理器或 Git Credential Manager 保存。

## 四、推送步骤（本地已初始化并提交）

本项目本地已完成 `git init` + 首次提交，只需配置远程并推送：

```bash
# 1) 配置远程（地址从控制台复制）
git remote add origin https://private-token:<你的Token>@<克隆域名>/<项目ID>/<仓库ID>.git

# 2) 确认远程
git remote -v

# 3) 推送 master
git push -u origin master
```

若远程仓库非空（有初始提交），先拉取再推：
```bash
git pull --rebase origin master
git push -u origin master
```

## 五、分支规范（Git Flow）

```
master              生产/交付分支（受保护，只允许 MR/Merge Request 合入）
 └─ develop         开发集成分支
     ├─ feature/xxx 功能分支
     └─ bugfix/xxx  缺陷修复分支
```

建议在 CodeArts Repo 为 `master` 配置**保护分支**：禁止直接推送，要求合并请求 + 评审 + 流水线通过。

## 六、提交信息规范

```
<type>(<scope>): <subject> #<任务或缺陷ID>

type: feat | fix | docs | style | refactor | test | chore | perf
scope: backend | ai | frontend | gateway | defect-model | docs | deploy
```

示例：
```
feat(ai): 增加缺陷识别熔断与降级 #12
fix(backend): 工单状态机非法流转返回 400 #34
docs(docs): 补充码道使用留痕索引 #7
```

## 七、仓库忽略规则（重要）

`.gitignore` 已排除以下内容，**严禁提交**：

| 类别 | 路径 | 原因 |
|---|---|---|
| 本地数据库与私钥 | `.local/`（含 `mysql-data/*.pem`） | 含数据库文件与私钥 |
| 环境密钥 | `**/.env` | 含 `SERVICE_TOKEN` 等敏感信息 |
| 依赖 | `**/node_modules/` | 体积巨大（约 190MB） |
| 构建产物 | `target/`、`dist/`、`build/`、`out/` | 可重新生成 |
| Python 缓存 | `__pycache__/`、`*.pyc`、`.pytest_cache/` | 可重新生成 |
| 训练输出 | `defect-model/runs/`、`defect-model/evidence/` | 可重新生成 |
| 截图工具 | `tools/shots/node_modules/`、`*.png` | 开发辅助，非作品 |
| 日志与临时 | `logs/`、`*.log`、`ci-out.txt` | 运行时产物 |

**保留** `**/.env.example` 作为配置模板。

## 八、体积与限制

- 排除上述内容后，仓库约 **55MB**（主要来自 `defect-model/dataset` 约 43MB 与 `weights/best.pt` 约 6MB）；
- CodeArts Repo：**HTTPS 单文件推送上限 200MB**（部分版本 500MB），远超本项目任何单文件；
- 若后续需要提交大文件（演示视频 >100MB），建议使用 Git LFS 或放入 OBS 并在文档中给出链接。

## 九、常见错误排查

| 报错 | 原因 | 解决 |
|---|---|---|
| `Authentication failed` | 用户名/密码或 Token 不对 | 重新获取 HTTPS 密码或 Token；注意用户名格式 `租户名/IAM用户名` |
| `SSL certificate problem` | 证书校验失败 | `git config --global http.sslVerify false`（仅内网环境） |
| `non-fast-forward` / `rejected` | 远程已有提交 | `git pull --rebase origin master` 后重推 |
| `remote: <CH.xxxx> HTTP Basic: Access denied` | 子账号缺少「编程访问」权限 | 联系租户管理员为用户勾选「编程访问」 |
| `Could not read from remote repository` | 未配置 SSH Key | 改用 HTTPS，或在「个人设置 > SSH密钥」配置公钥 |

## 十、参考

- 使用 HTTPS 协议克隆代码仓库到本地：https://support.huaweicloud.com/usermanual-codeartsrepo/codeartsrepo_03_0027.html
- 配置 HTTPS 密码：https://support.huaweicloud.com/usermanual-codeartsrepo/codeartsrepo_03_0004.html
- 配置访问令牌：https://support.huaweicloud.com/usermanual-codeartsrepo/codeartsrepo_03_0021.html
- 把本地 Git 仓导入 Repo：https://support.huaweicloud.com/usermanual-codeartsrepo/codeartsrepo_03_0009.html