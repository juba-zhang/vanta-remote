package com.vanta.remote.ui

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.vanta.remote.host.HostCore
import com.vanta.remote.host.HostService

/**
 * 透明中转页：从 Flutter 界面发起「投屏授权」，拿到的 MediaProjection 存进 HostCore，
 * 被控端就能免 root 采集画面 / 转发系统声音（控制端页的录屏也用同一套授权流程）。
 *
 * 存在这个单独 Activity 的原因：MediaProjection 的授权结果只能由 Activity 接收，
 * 而 Flutter 页面没有原生的 onActivityResult。
 */
class ProjectionPermActivity : Activity() {

    private var requested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        request()
    }

    private fun request() {
        if (requested) return
        requested = true
        try {
            val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(mgr.createScreenCaptureIntent(), REQ)
        } catch (t: Throwable) {
            HostCore.log("请求投屏授权失败: " + t.message)
            finish()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ) {
            finish()
            return
        }
        if (resultCode != RESULT_OK || data == null) {
            HostCore.log("未授权投屏：免 root 画面/声音不可用")
            finish()
            return
        }
        // Android 14+：调用 getMediaProjection 前必须已有 mediaProjection 类型的前台服务在跑
        try {
            val svc = Intent(this, HostService::class.java)
                .putExtra(HostService.EXTRA_PROJECTION_ONLY, true)
            startForegroundService(svc)
        } catch (t: Throwable) {
            HostCore.log("启动投屏前台服务失败: " + t.message)
        }
        Handler(Looper.getMainLooper()).postDelayed(Runnable {
            try {
                val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                val proj = mgr.getMediaProjection(resultCode, data)
                HostCore.projection = proj
                if (proj != null) {
                    proj.registerCallback(object : MediaProjection.Callback() {
                        override fun onStop() {
                            HostCore.projection = null
                            HostCore.log("投屏授权已失效（用户停止共享或系统回收）")
                        }
                    }, null)
                    HostCore.log("已获得投屏授权：免 root 画面采集与系统声音就绪")
                } else {
                    HostCore.log("获取投屏授权失败：返回空")
                }
            } catch (t: Throwable) {
                HostCore.log("获取投屏授权失败: " + t.javaClass.simpleName + ": " + t.message)
            }
            finish()
        }, 800L)
    }

    private companion object {
        const val REQ = 0x7A21
    }
}
