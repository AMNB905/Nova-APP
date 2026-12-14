package com.am.music.data.update

import android.util.Log
import com.tencent.tinker.lib.service.DefaultTinkerResultService
import com.tencent.tinker.lib.service.PatchResult
import com.tencent.tinker.lib.util.TinkerServiceInternals
import java.io.File

/**
 * 补丁应用结果回执。
 *
 * Tinker 自带的 [DefaultTinkerResultService] 在补丁成功后**直接把主进程杀掉**
 * （它默认「补丁等用户自己下次启动」）。我们的交互是弹窗问用户什么时候重启，
 * 主进程被它杀掉就成了「App 自己没了、弹窗根本来不及点」，「稍后」也就形同虚设。
 *
 * 所以这里只收掉干完活的 :patch 进程、清掉原始补丁文件，主进程继续跑；
 * 重启时机交给界面上的按钮（[HotfixManager.restartApp]）。
 */
class HotfixResultService : DefaultTinkerResultService() {

    override fun onPatchResult(result: PatchResult?) {
        if (result == null) return
        Log.i(
            TAG,
            "patch applied=" + result.isSuccess + " cost=" + result.totalCostTime + "ms",
        )
        // :patch 进程的活干完了，收掉它，别让它常驻
        runCatching { TinkerServiceInternals.killTinkerPatchServiceProcess(applicationContext) }
        // 原始补丁文件留着没用：tinker 目录里已经有一份解出来的
        runCatching {
            val raw = result.rawPatchFilePath
            if (!raw.isNullOrBlank()) deleteRawPatchFile(File(raw))
        }
        // 故意不调 super.onPatchResult：那里最后会 Process.killProcess(myPid())
    }

    private companion object {
        const val TAG = "Hotfix"
    }
}