# 仓库协作与提交规范

## 提交信息与发版日志语言

- 本仓库所有 `git commit` 提交信息（包括 Conventional Commits 的描述部分，例如 `ci(release): 新增 Telegram 频道发布与失败通知`）**必须使用简体中文**，禁止使用英文描述。
- 本仓库的 GitHub Release 更新日志、Telegram 频道发版通知文案及手动编写的更新日志，均**必须使用简体中文**输出（代码标识符、版本号、命令或专有名词除外）。
- 每次发布新版本前，应同步在 `app/src/main/java/com/av123/video/ui/screens/about/AppChangelog.kt` 的 `APP_CHANGELOG` 中补充对应版本的简体中文更新日志条目。

## 文档与提交用语规范

- 仅针对**仓库公开文档与对外发版文案**（包括 `git commit` 提交信息、`README.md`、GitHub Release 更新日志及 Telegram 频道发版通知）要求保持中性、技术化表达：站点统一简称为 `123` 与 `LTX`，人物统一称为「创作者」，条目代码称为「编号」，多版本表述采用「主线版 / 特别版 / LTX」等中性区分，禁止出现敏感词汇、原始域名后缀或特定内容分类用语。
- **例外**：应用内更新日志（`app/src/main/java/com/av123/video/ui/screens/about/AppChangelog.kt` 的 `APP_CHANGELOG`）仅在 App 内展示，**无需做中性化/替换处理**，可直接使用贴合实际功能与界面的自然表述。
- 调整文档或文案措辞时，对外提交信息与更新日志仅客观陈述变更本身（如 `更新 README`），不得在提交记录中体现字词替换或改写过程。

## Git 账号隔离与推送边界

- 本仓库提交作者必须保持为 `daweishimisi11 <360553218+daweishimisi11@users.noreply.github.com>`，严禁混用全局其他账号。
- 仅向 `origin`（`https://github.com/daweishimisi11/123.git`）推送分支或标签，禁止向 `upstream` 推送
