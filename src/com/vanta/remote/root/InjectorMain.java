package com.vanta.remote.root;

/**
 * 兼容入口：老版本用它拉起注入代理，现在统一走 {@link RootAgent}。
 *
 * 保留这个类是因为 App 侧可能因为升级时序仍然拼出旧类名；新代码请直接用 RootAgent。
 */
public final class InjectorMain {

    public static void main(String[] args) {
        RootAgent.main(args);
    }
}
