# 月流 · TsukiPageCurrent

![月流的月潮插画](app/src/main/res/drawable-nodpi/tpc_moon_tide.webp)

Android 客户端的新版界面与组件说明见 [月流界面设计](DESIGN.md)。

外观默认深色，可在「设置 → 应用主题」切换到浅色或跟随系统。

发现、书架、设置和缓存页的页头随列表滚动。长页面滑过一段距离后，右下角会出现回顶箭头。

月流（TPC）是一款原生 Android 漫画阅读器。支持多条件搜索、按阅读习惯调整的本机推荐、离线阅读和 PDF 导出。

**[下载 Android APK（1.5.5 RC2）](https://raw.githubusercontent.com/Tsuki-yb/TsukiPageCurrent/8a2b05ff25cd7f83142dd9991b4d68a52af6088e/TPC-1.5.5-rc2.apk)** · [1.5.5 RC2 发布与校验](https://github.com/Tsuki-yb/TsukiPageCurrent/releases/tag/v1.5.5-rc2) · [MIT 许可证](LICENSE)

## 安装与上手

安装包支持 **Android 7.0 及以上**的 `arm64-v8a` 和 `x86_64` 设备。首次打开会显示许可与使用须知。

1. **发现作品**。清空搜索框即可切换最多点赞、最新发布、最多浏览或图片最多。选择今天、本周或本月，可按该时段的浏览量排行。输入关键词后，可以按名称、标签、作者、作品、角色或 JM ID 找书，例如 `JM 12345`。
2. **阅读与续读**。点开作品后，首章就绪即可开始阅读。首页的「继续阅读」可恢复到上次的章节、页码和页内位置。
3. **保存作品**。阅读页的「离线 → 下载离线版」会将作品加入离线书架。需要独立文件时，点击「保存 PDF」，准备完成后选择保存位置。

## 搜索与筛选（1.4.0）

- **重搜**。点搜索框旁的「历史」查看最近 10 条。点一条记录会恢复关键词、范围、排序、时段和筛选条件。点「×」删除单条，「清空」需要确认。「查看全部」打开书架里的完整历史，最多保存 60 条，重复搜索置顶。
- **点标签找书**。发现页、阅读页、相似作品和书架中的标签可以直接点击，横滑可查看更多。阅读时点标签，再按系统返回键可回到原阅读位置。
- **多标签**。点「筛选」，从候选标签中点选，或用逗号分隔输入。也可在「标签」范围输入多个标签后点「搜索」。例如选中「晨光」和「海岸」，「任一即可」会保留至少命中一个的作品，「全部含有」只保留同时有两个标签的作品。「排除标签」中命中任何一项都会隐藏。标签按完整名称匹配，忽略大小写和全半角差异。
- **组合条件**。可同时限定标题、作者，排除标题中的指定字词。发现页还可隐藏观看历史或收藏中的作品。收藏、观看历史、离线书架支持各自的本地筛选。点「已筛选 → 重置」移除附加条件。

有关键词时，客户端逐页筛选来源返回的作品。没有关键词时，「任一即可」分别查询各标签（最多 8 个），按各自排名交替合并并按 JM ID 去重。「全部含有」查询第一个标签，再核对其他标签。只填作者或标题时按相应范围检索。只设置排除或隐藏条件时筛选当前榜单或推荐。来源缺少标签或作者信息时，对应的包含条件可能无法命中。连续 3 页没有新匹配时，可点底部继续查找。

## 推荐与隐私

在首页清空搜索框并重置筛选，再从排序菜单选择 **「为你推荐」**。作者、原作、角色和标签共同参与排序。收藏和打开作品都会提供线索，正文在前台显示约 16 秒后会获得更高权重。近期行为影响较大，30 天后的行为退出计算。

- 推荐优先采用作品信息中明确匹配的线索，首页前 12 条会减少同一作者和题材的连续出现。开启学习时，近期打开或有效阅读的作品及可识别的重复版本分别避开 24 小时和 30 天。
- 返回首页时优先重排已缓存的候选。检索线索变化或候选耗尽时会重新请求。缺少线索或匹配时会标明点赞榜兜底。
- 阅读期间会提前准备相似作品及首图，卡片显示在正文末尾。
- 收藏、历史和阅读行为记录保存在本机。匹配和排序在本机进行，客户端向第三方来源发送选中的检索词和内容请求。可在「设置 → 个性化推荐」关闭行为学习或清除行为记录。

## 阅读与缓存

| 场景 | 使用方式 |
| --- | --- |
| 浏览首图 | 发现页只加载作品首图。可设每行 1、2 或 3 个，关闭首图，或预加载可见区域下方 0–3 行。 |
| 预加载正文 | 可选仅加载可见页、提前 2／5／10／20 页或全册。当前阅读页优先下载和解码。 |
| 管理书架 | 收藏、观看历史、搜索历史和离线作品均可筛选。长按收藏或历史记录可删除该条。 |
| 清理与保留 | 「缓存管理」支持逐部清理首图、目录或正文。普通缓存默认保留 30 天，可调整时限或关闭自动清理。离线书架中的作品会保留缓存。 |
| 调整并发 | 总并发默认 3，可设为 1–8。后台预加载有独立上限，默认 2。 |

同一作品的首图、目录和正文分别缓存，重新打开时优先读取本机文件。章节加载失败时，可在目录单独重试。导出全册 PDF 需要目录和正文齐全。

## 构建与测试

需要 **完整 JDK 17**、**Android SDK Platform 35 和 Build Tools 35**，以及 **桌面 Python 3.13**。在仓库根目录执行：

```powershell
$env:JAVA_HOME = 'C:\path\to\jdk-17'
$env:ANDROID_HOME = 'C:\path\to\Android\Sdk'
$env:PAGECURRENT_BUILD_PYTHON = 'C:\path\to\python.exe'
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。构建会校验官方 JMComic wheel 的 SHA-256，并生成 `app/build/android-wheels/jmcomic-2.7.15+tpc.1-py3-none-any.whl`。已有官方 wheel 时，可通过 `PAGECURRENT_JMCOMIC_WHEEL` 指定路径。Android 使用 Chaquopy 和基于 Requests 的同步传输，联网遵循系统代理并校验 HTTPS 证书。

在独立的 Python 3.13 环境中运行宿主回归：

```powershell
python -m pip install 'app/build/android-wheels/jmcomic-2.7.15+tpc.1-py3-none-any.whl' requests
$env:PYTHONPATH = 'app/src/main/python'
python -m unittest discover -s tests
```

Android 回归在独立模拟器上运行。下列测试会清理测试设备上的月流缓存和书架记录。

```powershell
.\gradlew.bat :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w net.pagecurrent.reader.test/net.pagecurrent.reader.ReaderSmoke
```

使用 `-e scenario filters` 测试标签直搜、任一与全部匹配、去重分页、历史恢复和书架筛选。可使用 `-e scenario adversarial` 测试缺章恢复，退出并断网后用 `-e scenario reopened` 验证续读。系统代理测试使用 `-e scenario network`。完整结果及真实来源测试的限制见 [验收记录](QA.md)。

## 来源与许可

项目代码采用 [MIT 许可证](LICENSE)，第三方依赖遵循各自的许可。客户端使用 [JMComic](https://github.com/hect0x7/JMComic-Crawler-Python) 的搜索、章节和图片解析接口。内容范围和可用性取决于第三方来源及用户网络。第三方来源可能含成人内容，仅供符合当地要求的成年人使用。

[桌面图标设计](design/launcher-prompt.md) · [月潮插画](design/moon-tide.md)
