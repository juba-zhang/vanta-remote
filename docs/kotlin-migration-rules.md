# 安卓原生层 Java → Kotlin 迁移规则

目标：`src/com/vanta/remote/**` 下 40 个 Java 类整体改写为 Kotlin，行为与对外接口保持不变，
最终由 `flutter_app/android` 的 Gradle（Kotlin 2.1.10 / AGP 8.6.1 / JVM 11）编译，`src/` 同时是
`java.srcDirs` 与 `kotlin.srcDirs`。

## 硬性要求

1. **一一对应**：每个 `Xxx.java` 产出同目录的 `Xxx.kt`；包名、类名、公开成员名不变。
2. **静态类 → `object`**：原来是 `final class` + 全静态方法的工具类（`Util`、`Proto`、`Ui`
   这类），改成 `object`，方法加 `@JvmStatic`，常量用 `const val` 或 `@JvmField val`。
   调用方写法保持 `Util.foo(...)` 不变。
3. **内部类**：Java 的 `public static final class Entry` → Kotlin 的 `class Entry`（嵌套在
   `object` 或 `class` 内）；`static` 工厂方法放进 `companion object` 并 `@JvmStatic`。
4. **匿名内部类 → `object : X() { ... }` 或 lambda**；`Runnable`/`Handler` 回调可以保留
   `object : Runnable` 写法，不要为了优雅改动执行顺序或线程。
5. **字段 → 属性**：`public String name` → `var name: String = ""`；只读的用 `val`。
   不要在 getter 里加副作用。
6. **可空性**：Java 里可能为 null 的引用用 `String?` / `Any?`；确实按 Java 语义会 NPE 的地方
   才用 `!!`。`@Nullable` 参数在 Kotlin 里用可空类型 + 默认值或显式判断。
7. **常量名不变**：`TOKEN_TTL_MS`、`MODE_LAN` 等保持原样，用 `const val`（顶层或在 companion
   里）。Java 里的十六进制常量若超出 `Long.MAX_VALUE`，用等值的十进制负数（加注释写原始值）。
8. **不能保留同名 Java 文件**：迁移完成后 `.java` 由主控统一删除，不要自己删。
9. **不改逻辑**：不要"顺手优化"、不要合并方法、不要改循环边界、不要改动
   `synchronized`/`volatile`/重试次数/超时常量/线程优先级。
10. **中文原样保留**：注释和字符串里的中文必须逐字保留（源文件是 UTF-8，用 read 工具读，
    不要用 PowerShell 的 Get-Content，后者会显示成乱码）。
11. **API 级别**：`minSdk 24`、`compileSdk 35`，用到的反射 / 隐藏 API 保持原有写法
    （`Class.forName`、`getDeclaredMethod` 等照抄）。
12. **不要引入新依赖**：不引 AndroidX，不加 `kotlinx-coroutines`；线程仍用 `Thread`/`Handler`。
    注意：Kotlin 标准库已随插件自带，`kotlin.concurrent.thread` 可用但不强制。

## 已知命名冲突

- `History.when(long)`：`when` 是 Kotlin 关键字，改名为 `whenText(long)`，调用点同步改。

## 编译顺序

先写 Kotlin，全部写完后主控删除同包 `.java`，再跑
`flutter_app/android/gradlew :app:compileDebugKotlin` 迭代修错。
