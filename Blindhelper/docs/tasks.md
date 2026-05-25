# 开发任务列表

- [ ] **阶段 1: 项目基础与架构**
    - [ ] 创建 `InsightAccessibilityService` 类继承 `AccessibilityService`。
    - [ ] 配置 `accessibility_service_config.xml` (标志位, 反馈类型)。
    - [ ] 在 `AndroidManifest.xml` 中注册服务。
    - [ ] 实现基础的 `onAccessibilityEvent` 日志记录，理解事件流。
    - [ ] 创建一个简单的主界面 `MainActivity`，检查权限状态并引导用户前往无障碍设置。

- [ ] **阶段 2: 屏幕内容分析**
    - [ ] 实现 `ScreenAnalyzer` 工具类，用于遍历 `AccessibilityNodeInfo` 层级。
    - [ ] 创建 `TextExtractor` 从屏幕节点中提取文本。
    - [ ] 实现 `ContextDetector` 识别当前应用 (包名) 和屏幕类型 (列表, 文章, 对话框)。

- [ ] **阶段 3: 无感 OCR (视觉皮层)**
    - [ ] 添加 Google ML Kit Text Recognition 依赖。
    - [ ] 实现 `OcrEngine` 类用于端侧文字识别。
    - [ ] 创建逻辑：检测无 `contentDescription` 的焦点节点。
    - [ ] 实现后台截图机制 (利用 `AccessibilityService` 访问节点边界)。
    - [ ] 将 OCR 结果无缝整合回反馈循环 (播报结果)。

- [ ] **阶段 4: 智能场景 (认知核心)**
    - [ ] 实现 `RegexMatcher` 提取关键信息 (验证码)。
    - [ ] 实现 `SmartActionManager` 管理特定场景的操作 (如双击复制验证码)。
    - [ ] 针对长文本节点，提供“全文朗读”操作。

- [ ] **阶段 5: 交互与打磨**
    - [ ] 在服务中实现 `GestureDetector` (使用 `onGesture`)。
    - [ ] 添加特定手势：
        - [ ] 双指长按触发上下文分析。
        - [ ] 三指点击触发特定功能 (可选)。
    - [ ] 添加震动反馈 (Haptic Feedback)。
    - [ ] 添加音效 (Earcons) 用于状态变更 (处理中, 完成, 错误)。

- [ ] **阶段 6: 优化与发布**
    - [ ] 实现 OCR 结果缓存 (LRU Cache)。
    - [ ] 添加电池优化检查。
    - [ ] 编写隐私政策 (无障碍服务必须)。
    - [ ] 开启 TalkBack 进行最终测试 (确保无冲突)。
