package com.am.music.data.security

import android.util.Base64
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * 接口地址、keyId、主密钥的「不明文」存放处。
 *
 * 现实前提：客户端代码只要被完整逆向，任何**随包分发**的密钥最终都能被取出，
 * 所以这里不假装能做到「不可提取」，只做两件有实际效果的事：
 *
 * 1. dex 里搜不到 `xiaorou.top`、那串 64 位密钥、`k2` 这类特征串——
 *    `strings`、jadx 全文搜索、崩溃日志里都拿不到现成答案；
 * 2. 解出来要跑一遍「按索引重排种子 → 逐条加盐派生密钥 → AES 解包」，
 *    必须读懂代码并动态跟进，成本远高于 grep。
 *
 * 真正的防线在服务端：票据绑定设备、激活有配额、可一键吊销、有审计日志。
 * 即密钥被挖出来也不等于能刷量——能不能用是服务端说了算。
 *
 * 每个 blob = base64(salt8 || AES-256-ECB/PKCS7(sha256(seed + salt)))
 */
internal object Secrets {

    private val SEED_PARTS = arrayOf(
        "b8e4", "3c7a", "d1f9", "56ab", "0e2d", "9f4c", "7a15", "e30b",
    )
    private val SEED_ORDER = intArrayOf(5, 2, 7, 0, 4, 1, 6, 3)

    private const val BASE_URL_BLOB = "BMdEvDf3RXXAV73Cmd+P07uXY2R9+Hhq0t4eige5SN4wv4KMtQaznQ=="
    private const val KEY_ID_BLOB = "XYH3CivkkTdU+bk4XSvGyOJbZpFAXKX2"
    private const val PATHS_BLOB = "Ydl/STK5saIZkUcBXMDaH4+9tmVtBkHnfImP+PCE8xx1MK3AOPg9FFC4w1/N3idBBRlK4Vc3nstRheZ/tv8LAgN/hUh2pM2wcf5M5Qa6TxJDmM6oqEATHA9CAkGmPx6/Pu0Hmy6GMZAmZfCxx1nTbRICQDBWEUENTrsmqzSOmp83xWiCiOBh1oKGFs5ruIBnTqm+rZ1g4muOrRSwhnFeufYhralDey7l8QnE6fs5p8EEN49HurqmZg2F1Tm56pDBKLIcwQY2Gg7Hvq+JrSP2h3ZQYR+55i3n2PWhryMcn7SEq6+wOzgj6VY/T03MjssfN7qSsAgFK8EfwnLS/DVlm94u58oMWCFedl98Z8iuGoaSmjDr5bKuVm5dMURaABOw/Cm7AnITH2BJMEG4sTDqdKcTuRad4Ftwqj/I6ozySWKksibECQGHFMqv1ft1dYNnoOqUGeYWHq2waPSdf9vtdiVTOg/XL9DQqHRxx06ncLfXt7MDl6m59HahPbpKri6Nz40T34qQVAIza1th+6BehTPP2GT1mjSougB2KI1W5b9xb0gZRAsnzXa+fFz9yxr1BDzpF4cGsPwhLTTb98acodSv3/tP6iGLtKVSVDX88yXoU5DeRWPj5BXGh/3CUl9NfxM4x7kLFrHSTIPniFtcoQyP3Foo+ReOd22EXKVsvA7DAZzjIVZkA5Eyet+S/7ZCwJ5dVctvWutIH6Uvt9IrXngc3CIasm9lHWnMymL9CwLmuSJ17emBpaVH5rZM56XjO4C9T0kQJvdyresfBPYHefLZC4HCMYtx3XZO87/u0i3h/iqbZjvFrkbEb80yOacBOL/jwlF7dwbvaSwPlDfTW9+qJJovxMw63FUF5mv2m53+1ebygVqXEI1kf+rORe5skrt2/Ee/ZZhLsfyc3j3wppKkM5uQP0RUqm4jLmsm6e9G+XUmSg48uo9+/v645CM3dIyckye2zjcpFUyROXPeDETeDaNv4OKQKiGWzRT4Ns2qL0vYjdSQsPOl704Snqrwn9G32EoRwDb8Ic5k/YiJQjYU4kqi83EunbtrfxkSE63K5q/TAD46xgDegdj5rtyT6XwHr5BprFw/HEJWas2xVPPfOxrxCa7ZxlDHyF8KFNf+LiPtCgH/sU8b5fBzosUh8dfe1khxdbc2jxKBySZcrGLT5zUagqLOSt3j1GQWVB9H9ftRcCWaHdwYUKqAKTiE2/DfqRxog27H4XPPOWvGP4JYGd7ljbHR69CLMWABoKktOVQpmhHvARyokT9yXKImfq8vS2zh4aKYv1Ff6p7ttmziyA1Vef+M8RU+gXSVWQ6/pF44bvlRcvFA4Vn93yC+Ua/z2Ve30UAeq3isJF6U8sKeaVGpvxNY48s6rtE8wbSgXNbaorZ7gx6aZMul+LXROY2Rm4ZmXfd3HLb3I7iVXHPqql/G6msTfKKqU+J7nlaZvVgBxDDguMHCsCjQZ0Uz019fXsXshC1De/TUInCBDS7pyl1iRCXzV6qq5v78XbrHjr1bWVXbnoCTY/VaqiwEIoMSTx98Qk54iVeu3b0xcyARXuFFTfL2Uq6FqlnStv0qfpSjvm46f3PwggrDkh1lVQQ7z0FuoW7NzCq+Uy8RTgc9Y6aA9QSnxUOebpOXJB29TUgkrC9bilnPMF1ruUqhMQpoA8Zdpd9AwYdBLp09+j2ohq/zw/i38A3evqNhAFHG3LxlOvGH0H3+JAgrxcCy0yjD8zQDmtTR37jZI0T+Em3pbz1Dj9/vNBi9Ux5VKXqvFfqfxnpuLTjYNq2hriL7j2M9iFjRBSDGln008X0Yfqz9geK4BX5FDGxkiq3ghBktAad3P/BFSgt1+wQmnTDwUBI3Ebs/n5GlKPEllsCDe9z/UK7+MiH7"
    private const val APP_SECRET_BLOB = "MeC3TYoSxW/GoiR7AVNOLWwbBv07YqeMTewjwpTCssd/vXRkRuubQ6LSUiGNfHJ/w+yTatl40/uw7NEPBX/YaSYPgGgQ40E/9LBqLJA+//pOiJ+GtTblnQ=="

    private val seed: ByteArray by lazy {
        val joined = buildString {
            for (index in SEED_ORDER) append(SEED_PARTS[index])
            append("|am|core")
        }
        MessageDigest.getInstance("SHA-256").digest(joined.toByteArray(Charsets.UTF_8))
    }

    val baseUrl: String by lazy { open(BASE_URL_BLOB) }
    val keyId: String by lazy { open(KEY_ID_BLOB) }
    val appSecret: String by lazy { open(APP_SECRET_BLOB) }

    /**
     * 接口路径表：`p01=qq/api/search` 这种「短 ID → 真实路径」的整表密文。
     *
     * 为什么连路径也藏：域名藏住了，但 `qq/api/search` 这种串留在 dex 里，
     * 逆向的人只要拿到域名就能把整套接口拼出来。改成表之后，dex 里只剩 `p01` 这类
     * 无语义短键，真实路径只在运行期内存里出现（可读进程内存的人仍然能拿到，
     * 但那已经需要 ptrace / 内存 dump，不再是 `strings` 级别的成本）。
     *
     * **加新接口时**：往表里追加 `pNN=真实路径`，重新加密整表替换 [PATHS_BLOB]，
     * 再在调用处用 `Secrets.path("pNN")`。
     */
    private val paths: Map<String, String> by lazy {
        open(PATHS_BLOB)
            .lineSequence()
            .mapNotNull { line ->
                val at = line.indexOf('=')
                if (at <= 0) null else line.substring(0, at).trim() to line.substring(at + 1).trim()
            }
            .toMap()
    }

    fun path(id: String): String = paths[id] ?: id

    private fun open(blob: String): String {
        val raw = Base64.decode(blob, Base64.NO_WRAP)
        val salt = raw.copyOfRange(0, 8)
        val body = raw.copyOfRange(8, raw.size)
        val key = MessageDigest.getInstance("SHA-256").digest(seed + salt)
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        return String(cipher.doFinal(body), Charsets.UTF_8)
    }
}
