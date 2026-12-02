package com.vanta.remote.host

/**
 * PIN 来源：支持运行期轮换 / 过期，所以握手时不能只传一个字符串。
 *
 * - currentPin()：当前有效 PIN（随机模式下过期会自动换成新的）
 * - expired()：是否处于「已过期，停止接受新连接」状态（自定义 PIN 到期时）
 */
interface PinGate {
    fun currentPin(): String

    fun expired(): Boolean
}
