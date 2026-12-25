# 云备份、自动调度与二维码

## 范围

云备份、自动调度与二维码。规则定位：cloud-backup / WebDAV 配置二维码；完整备份模块。

## 必读源码

`CloudBackupFragment`、`CloudSettings`、`CloudBackupManager`、`CloudStore`、`CloudBackupWorker`、`WebDavQrController`、`WebDavQrCodec`。

## 约束

- 仅 HTTPS WebDAV，保留证书、重定向、防覆盖和加密验证。旧非 WebDAV 自动目标停用并返回空配置，不自动切换或复用凭据。确认保存替换旧配置；断开清本机凭据，不删远端。
- 新配置默认保存密码和每日自动，确认有效后生效，旧选择保留。检查真实 Wi-Fi transport；分渠道、设备隔离，仅清本设备自动历史，默认保留 15。正式恢复复用预检缓存，不再次下载；遵循[合并契约](backup.md)。
- 配置码明文含登录密码，每次默认不含备份密码，先确认风险。仅本机生成识别，不导出完整配置、调度、保留数或设备信息。相机只传内存 token；明确分享才写 cache/webdav_qr，后续进入或分享清理过期文件。
- 导入确认仅填草稿，未带密码清旧备份密码，取消保存密码和自动勾选，保留 keep，清列表和预检。不保存、不调度、不联网。真实服务、扫码与分享需专项授权。

## 测试入口

CloudConfigTest、CloudRetentionTest、CloudCryptoTest、WebDavQrCodecTest。
