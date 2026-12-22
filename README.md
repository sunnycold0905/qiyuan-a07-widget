# 启源 A07 桌面小部件（解锁 / 闭锁）

给长安启源 A07（首批）车主用的安卓小部件 App：官方启源 App 没有给这款车做桌面小部件，
这个 App 走官方 App 同一条**云端接口**（`https://m.iov.changan.com.cn`），
桌面小部件点一下就能解锁 / 闭锁，不用再打开启源 App 一层层点。

> 注意：这是云端远程控车，**不是蓝牙钥匙直连**，手机需要有网，指令经云端下发到车，
> 一般几秒到几十秒生效；车深度休眠时可能更慢或失败，属云端链路本身的限制。

## 功能

- v5：首页/我的/登录改为 WebView 液态玻璃页面（assets/index.html，
  liquid-glass-ui 组件 + Muse 单个归一按钮素材同尺寸孔洞嵌入），
  下拉刷新，JS 桥接现有云端 Api 控车；桌面小部件仍原生 RemoteViews，
  插画背景 + 玻璃续航牌 + 单层玻璃 dock（6 个归一素材按钮）。

- 主界面：学官方中组件的车况卡（大字续航 + 电量/锁状态小字 + 更新时间 +
  晚晚 Q 版开敞篷小车帧动画）+ 快捷操作图标网格（解锁/闭锁/寻车/刷新/
  空调/后备箱/车窗开关键/速冷/速热）；
  账号登录展开显示：手机号 + 短信验证码登录，填 6 位控车码保存。
- 桌面小部件（4×2 中组件，可拉伸）：浅色渐变卡，大字续航、电量/锁状态、
  更新时间、晚晚 Q 版敞篷车，底图标排解锁/闭锁/空调开关/后备箱开关/车窗开关/寻车，
  右上刷新；点击后台执行，Toast 反馈并回读更新；点小车打开主界面。
  动画说明：RemoteViews 的帧动画在多数桌面不自动播放，小部件每次
  更新/点击切一帧（起伏/眨眼/轮辐/速度线），App 内为真帧动画。
- 空调/后备箱/车窗合并成一个开关键（解锁/闭锁仍是两个键，寻车/刷新不变）：
  点一下切换开/关，状态保存在本地 Prefs，App 与小部件共用同一份，
  指令下发成功后才翻转状态，底色/图标颜色/文字（·开/·关）随状态变。
  注意状态是本地记录的，若在官方 App 里改过空调/后备箱/车窗，
  这里显示可能与实车不一致，点一次会按本地状态的反方向下发。
- 空调指令带实测参数：OpenAir {airStatus:1, temperature, windLevel}，
  速冷=18℃+5 档风、速热=32℃+5 档风，CloseAir {airStatus:0}。
- 风控 1004 时：主界面自动展开短信授权区，走「获取校验码 → 填码 → 完成短信授权」，
  一次授权可用很久，之后小部件可直接连发。
- token 约 1 小时过期，App 用 refresh token 自动续期；续不了会提示重新登录。
- 零第三方依赖：Kotlin 原生，网络 `HttpURLConnection`，JSON 用系统 `org.json`。
- 隐私：代码里没有任何写死的手机号/账号。token、refresh token、控车码用
  AndroidKeyStore 的 AES-256-GCM 密钥加密后存 `MODE_PRIVATE` SharedPreferences，
  不上传任何第三方服务器（只连长安官方域名）。

## 怎么拿到 APK

本工程在无 Java / Android SDK 的环境里编写，**没有现成 APK**，二选一编译：

### 方法一：GitHub Actions 自动编译（推荐，不用装软件）

1. 把整个 `QiyuanWidget` 目录推到你自己的 GitHub 仓库（私有仓库也行）。
2. 打开仓库的 Actions 页，`Build APK` 会自动跑（也可手动 Run workflow）。
3. 跑完在该次运行的 Artifacts 里下载 `QiyuanWidget-debug-apk`，解压得到 `app-debug.apk`。
4. 传到手机安装（需允许「安装未知应用」）。

### 方法二：Android Studio 本地编译

1. 电脑装 Android Studio，Open 打开 `QiyuanWidget` 目录，等 Gradle 同步完
   （首次会下载 Gradle 8.7 / AGP 8.5.2 / Kotlin 1.9.24，需要联网）。
2. 手机开 USB 调试连电脑，点 Run 直接装；或菜单 Build → Build APK(s)，
   产物在 `app/build/outputs/apk/debug/app-debug.apk`。

## 使用步骤

1. 打开 App，填手机号 → 获取验证码 → 填短信码 → 登录。
2. 填 6 位控车码（就是启源 App 里控车用的那个 PIN）→ 保存。
3. 先在主界面点一次「解锁」试试：
   - 若提示风控 1004，按展开的短信授权区走一遍（获取校验码 → 填码 → 完成授权），再点解锁。
   - 1 分钟内别重复取短信码，会被限流（40003）。
4. 回桌面长按空白处 → 小部件 → 找到「启源A07解锁/闭锁」→ 拖到桌面。
   之后点小部件图标即可控车；卡片显示最近一次续航/电量/锁状态和更新时间。
5. 小米手机注意：把本 App 的自启动和后台运行权限放开（设置 → 应用 → 本 App →
   省电策略选「无限制」），否则小部件点击可能被系统杀后台没反应。

## 接口说明（供维护）

参考开源项目 bilibiligta/changan-qiyuan（Home Assistant 集成）的实测结论：

| 步骤 | 接口 |
|---|---|
| 发登录短信 | POST `/api/sms/sendAuthcode` {phone, type:1} |
| 短信登录 | POST `/api/user/mobileLogin` {phone, verifyCode} → token/refreshToken |
| 取 carId | GET `/app2/api/v3/car/detail?token=&type=0`（登录响应里 carId 恒为 null） |
| 车况 | POST `/app2/api/car/data?token=` {carId, keys:*} |
| RSA 公钥 | GET `/app2/api/security/key?token=` → base64 DER 公钥 |
| 一次性校验串 | POST `/app2/api/control/createPinVerifyCode?token=` {carId} |
| 下发指令 | POST `/app2/api/control/execute?token=` {carId, cmd, pin=RSA控车码, pinVerifyCode} |
| 控车短信 | POST `/app2/api/code/cac/sms?token=` {mobile, usage:carControl} |
| 短信授权 | POST `/app2/api/control/auth?token=` {carId, authCode} |
| 续期 token | GET `/cac/api/v1/oauth2/refresh_token?client_id=&refresh_token=&grant_type=refresh_token` |

踩坑点：token 走 query 不是 header；请求体必须 form-urlencoded 不能是 JSON；
控车码必须 RSA PKCS#1 v1.5 加密，明文报解密失败；pinVerifyCode 一次一用；
cmd 解锁 `UnLockDoor`、闭锁 `LockDoor`、寻车 `SearchCar`（寻车在深度休眠时
实测可能 90 秒超时，失败属正常）；code 999 是上一条指令未执行完，等 10 秒重试；
车况锁字段 `leftFrontDoorLock`：0=已锁，1=未锁。

## 风险提示

- 远程控车有真实风险：手机丢失且 App 已登录时，他人可解锁车辆。
  请给手机设锁屏密码，不要把装好登录态的 APK/手机借给不可信的人。
- 接口是官方 App 的非公开接口，长安改版后可能失效；使用可能违反长安用户协议，
  风险自负。本项目与长安汽车无任何关联。

## UI 与车名（2026-12-22）
- 按 Muse 设计图还原：小部件 4x2 背景为晚晚敞篷车横屏动画帧 + 毛玻璃层 + 续航大字 + 底部玻璃条 6 圆形图标按钮（解锁/闭锁/空调/后备箱/车窗/寻车，后三者开关键状态色）。
- App 主页面简化：横屏 16:9 动画 + 玻璃续航牌 + 快捷操作圆形玻璃按钮网格，右上角「账号 ›」进入登录第二页面（手机号/验证码/控车码/车名/退出登录）。
- 车名：登录后从 car/detail 接口取（carName 等字段），取不到显示「启源A07」；账号页可改车名存本地，显示优先本地改的，留空恢复接口车名。未写死柠檬小车。
- 字体：打包小米 MiSans Regular/Semibold 子集（约 149K/个，含界面用字，缺字回退系统字体）。
