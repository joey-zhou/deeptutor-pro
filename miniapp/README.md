# deeptutor-pro WeChat Mini Program Reference Client

基于 **uni-app (Vue 3 + TypeScript)** 的微信小程序参考端，直接对接 `deeptutor-pro` 后端 `/api/miniapp/**` 与 `/api/billing/**` 接口：

- **微信登录与扫码进班**（`src/pages/index/index.vue`）：`wx.login` 换取机构会话 + 扫码班级二维码自动入班。
- **手机端语音 / 拍照问作业**（`src/pages/tutor/tutor.vue`）：拍题识题与语音提问，自动关联教材原页出处并强制经过未成年防沉迷闸门。
- **家长每周学情简报**（`src/pages/report/report.vue`）：仅可查看已绑定学员的近 7 日学习数据、薄弱知识点与夜间守护状态。
- **课时包与月卡订阅**（`src/pages/packages/packages.vue`）：拉取机构课时包目录并拉起微信支付下单。

## 快速开发

```bash
cd miniapp
pnpm install
# 在 manifest.json 中填入小程序 appid，配置 VITE_API_BASE_URL 指向服务端地址
pnpm run dev:mp-weixin
```

编译产物位于 `dist/dev/mp-weixin`，直接使用微信开发者工具导入预览即可。
