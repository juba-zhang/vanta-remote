// 液态玻璃底部导航的公共入口。
//
// 具体实现在 `glass/` 目录：
//
// * `glass/glass_tokens.dart`   —— 尺寸 / 弹簧 / 配色令牌（对齐 Kyant 源码）
// * `glass/damped_drag.dart`    —— 弹簧积分、拖拽位移、甩动
// * `glass/glass_painters.dart` —— 高光、内阴影、色散、环境光
// * `glass/liquid_dock.dart`    —— 组件装配
export 'glass/liquid_dock.dart' show VantaDockItem, VantaLiquidDock;
