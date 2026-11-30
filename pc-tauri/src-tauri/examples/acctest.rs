//! 账号客户端冒烟测试：连真实的 vanta-account 服务走一遍
//! 用法：cargo run --example acctest -- http://127.0.0.1:9100

#[path = "../src/account.rs"]
mod account;

fn main() {
    let server = std::env::args()
        .nth(1)
        .unwrap_or_else(|| "http://127.0.0.1:9100".to_string());
    let account_name = format!("t{}", std::process::id() % 100000);

    println!("== 注册 {account_name} ==");
    let a = account::register(&server, &account_name, "pw123456", "测试机").expect("注册失败");
    println!("token={}… account={} nick={}", &a.token[..12.min(a.token.len())], a.account, a.nickname);

    println!("== 重复注册应失败 ==");
    match account::register(&server, &account_name, "pw123456", "测试机") {
        Ok(_) => panic!("重复注册竟然成功"),
        Err(e) => println!("预期失败: {e}"),
    }

    println!("== 登录 ==");
    let mut a = account::login(&server, &account_name, "pw123456").expect("登录失败");
    println!("登录成功");

    println!("== 错误密码应失败 ==");
    match account::login(&server, &account_name, "wrong") {
        Ok(_) => panic!("错误密码竟然成功"),
        Err(e) => println!("预期失败: {e}"),
    }

    println!("== /api/me ==");
    let me = account::me(&a).expect("me 失败");
    println!("{}", me);

    println!("== 绑定本机设备 ==");
    let (id, secret) = account::bind_device(&mut a, "测试电脑").expect("绑定失败");
    println!("deviceId={id} secret={}…", &secret[..8.min(secret.len())]);

    println!("== 心跳（带中继码） ==");
    account::heartbeat(&a, "RELAY99", "relay.example.com", 9443, "192.168.1.50", 8899)
        .expect("心跳失败");
    println!("心跳成功");

    println!("== 设备列表 ==");
    let list = account::list_devices(&a).expect("列表失败");
    println!("{}", serde_json::to_string_pretty(&list).unwrap());

    println!("== 按 ID 查询 ==");
    let one = account::find_device(&a, &id).expect("查询失败");
    println!("{}", one);

    println!("== 解绑 ==");
    account::unbind(&a, &id).expect("解绑失败");
    let list2 = account::list_devices(&a).expect("列表失败");
    println!("{}", list2);

    // 清理本地持久化，避免污染
    let _ = account::clear();
    println!("\n全部通过 ✓");
}
