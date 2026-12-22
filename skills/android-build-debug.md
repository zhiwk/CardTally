# Android Debug 编译 Skill

用于在 CardTally 中执行本地 Android Debug 构建，并确认 `debug apk` 是否成功产出。

只有用户明确要求构建时才执行本 Skill 中的 Gradle 命令；代码修改完成后不自动构建。构建要求本身也不代表已获准安装 APK 或执行真机验证。

## 适用场景

- 需要验证当前改动是否还能成功编译
- 需要生成 `debug apk` 供真机安装
- 需要在进一步安装或截图前先确认构建通过

## 核心规则

1. 优先使用仓库自带 wrapper
2. 用户明确要求 Debug 构建时执行 `assembleDebug`；`verification` flavor（仅供隔离设备测试）会把变体名拆成 `devDebug`，等价显式任务是 `:app:assembleEverydayDebug`
3. 同一工作区里的 Gradle 构建与测试命令默认串行，不要并发执行
4. 会重置数据库的设备测试只在 `:app:connectedVerificationDebugAndroidTest` 下运行，不要在 `dev` 变体上跑

## 推荐命令

### Windows

```powershell
.\gradlew.bat assembleDebug
```

### macOS / Linux

```bash
./gradlew assembleDebug
```

## 成功判定

至少同时确认这两点：

1. Gradle 输出包含 `BUILD SUCCESSFUL`
2. APK 位于 `app/build/outputs/apk/debug/app-debug.apk`

## 失败判读

优先区分两类问题：

### 真实代码或资源错误

- Kotlin 编译失败
- 资源缺失
- Manifest 或 XML 错误

### 并发导致的中间产物冲突

- `Tool execution aborted`
- `FileNotFoundException` 指向 `app/build/intermediates/...`
- Dex 或 desugar 中间目录异常

如果用户已要求构建且怀疑是并发问题，先停止其他 Gradle 任务，再单独重跑一次 `assembleDebug`；不要在未获要求时自行重跑。

## 推荐执行顺序

1. 确认用户已明确要求 Debug 构建
2. 确认当前就在仓库根目录
3. 执行 `assembleDebug`
4. 检查 `BUILD SUCCESSFUL`
5. 检查 `app/build/outputs/apk/debug/app-debug.apk` 是否存在
6. 只有用户另行要求安装时，再使用 `skills/android-install-debug-apk.md`

## 临时 dev 交付与构建标识

仅在用户明确要求交付临时 dev 包时执行；构建授权本身不自动包含上传、对外分发或新增渠道授权。

- 优先使用所有者已认可的投放渠道，沿用现有临时下载流程：只发布本次构建产物副本，按约定过期时间（现有流程约 1 小时，以每次交付注明为准）由系统定时器仅删除公开副本，保留本机原产物；临时下载地址不写入仓库。
- 新第三方或新服务商须先向所有者确认，说明服务商、交付范围、过期时间和接收方后再上传。
- 每次交付注明服务商/渠道、范围（仅哪次 dev 构建与哪些文件）、过期时间、dev 与正式版区别：dev 是 Debug 包（applicationId `com.example.cardtally`），与正式版（applicationId `com.example.cardtally.release`）数据沙箱隔离，不是正式发布，也不能替代 release 或保证升级兼容。
- 不上传签名材料、密钥、用户财务数据、日志或本机配置，不扩展应用自身的外发或统计范围。
- 每次成功构建后立即采集与交付构建标识，避免版本名/版本码长期不变或复制旧包时冒充当前构建。Windows：

  ```powershell
  # 1. 构建成功后立即运行一次，采集本次构建来源并生成标识
  .\scripts\write-build-info.ps1 -ApkPath app/build/outputs/apk/debug/app-debug.apk -Capture

  # 2. 交付前可再次运行校验/重写标识（不读取当前仓库或文件时间）
  .\scripts\write-build-info.ps1 -ApkPath app/build/outputs/apk/debug/app-debug.apk
  ```

  macOS / Linux（需 `pwsh`）：

  ```bash
  pwsh ./scripts/write-build-info.ps1 -ApkPath app/build/outputs/apk/debug/app-debug.apk -Capture
  pwsh ./scripts/write-build-info.ps1 -ApkPath app/build/outputs/apk/debug/app-debug.apk
  ```

  `-Capture` 是唯一读取当前提交、工作区脏状态和当前 UTC 时间的分支，它们与 APK 的实际 SHA-256 一起写入同目录的 `app-debug.build-source.txt`；默认在 APK 旁写入 `app-debug.build-info.txt`，不改变固定输出路径 `app/build/outputs/apk/debug/app-debug.apk`，也不联网或写入应用数据。之后生成/重写标识只读取与该 APK SHA-256 完全匹配的构建来源，绝不从当前仓库状态或文件修改时间反推。标识包含实际 APK 解析出的渠道、包名、版本名/版本码、是否可调试和 SHA-256；提交、`worktree_dirty`、`build_time_utc` 只来自匹配的来源文件，来源缺失、SHA 不匹配或格式异常时对应值明确写 `unknown`，并用 `source=missing|mismatch|invalid` 标明，只有匹配时为 `source=matched`。可用 `-AaptPath` 指定 `aapt`。

  已有旧 APK 没有匹配来源时会得到 `unknown`，不能冒充当前构建；不要把旧 APK 当作新构建运行 `-Capture`，不要跨 APK 复制来源文件，也不要在构建失败或未重建后重写来源。若 `source=matched` 且 `worktree_dirty=true`，交付时必须明确注明含未提交修改；交付前核对标识 SHA-256 与实际交付 APK 一致。

## 一句话记忆

> 在 CardTally 里，仅在用户明确要求时用 wrapper 跑 `assembleDebug`；安装、真机验证或临时交付也需明确要求。
