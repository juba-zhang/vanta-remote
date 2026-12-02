fn main() {
    // 界面文件改动后要让 tauri-build 重新生成资源清单，否则内嵌的还是旧 UI
    println!("cargo:rerun-if-changed=../ui");
    for entry in std::fs::read_dir("../ui").into_iter().flatten().flatten() {
        println!("cargo:rerun-if-changed={}", entry.path().display());
    }
    tauri_build::build()
}