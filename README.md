# 岸页 Anye

岸页是一款支持 EPUB 和 PDF 的 Android 离线阅读器。适用于 Android 8.0 及以上版本的手机和平板。

## 安装

打开 [岸页 v0.6 发布页](https://github.com/YZYxx694/anye/releases/tag/v0.6)，在 **Assets** 中下载 `anye-0.6-release.apk`。在安卓设备上打开该文件，按系统提示完成安装。

如果手机上已有调试版，Android 会因为签名不同而拒绝覆盖安装。卸载调试版会删除它的书库副本和阅读进度。请先确认原始书籍文件仍可访问，再卸载并安装 Release 版。

## 阅读

- 在书库点「＋ 导入」，可一次选择多本 EPUB 和 PDF。书籍复制到应用内部存储，之后可离线阅读。
- 书架显示 EPUB 封面或 PDF 首页。在书名旁点「⋯」可删除应用内副本及阅读进度，原文件会保留。
- EPUB 支持目录、连续滚动、横向按屏翻页和跟手卷页。在「阅读设置」里调整字体、字号和行距。设置和进度按书保存。
- PDF 保留原始排版，左右翻页，点页码可以跳转。
- 在线入口在系统浏览器打开用户填写的 HTTPS 地址。请只下载有权获取的书籍。下载后可从系统文件选择器导入，也可从其他应用分享 EPUB 或 PDF 到岸页。项目没有附带书籍或第三方服务凭据。

## 构建

克隆或下载本仓库的源码，在 Android Studio 打开仓库根目录。项目使用 JDK 17、Android SDK 35、Android Gradle Plugin 8.7.3 和 Gradle 8.9。

在 Android Studio 中同步 Gradle 后，点 Run 可运行调试版。用配置好的命令行工具运行 `gradle :app:assembleRelease` 可生成未签名的 Release APK。分发前请使用自己的发布密钥签名。已分发的 Release 版需要使用同一把密钥签署后续更新。

## 许可证

本项目采用 [MIT 许可证](./LICENSE)。
