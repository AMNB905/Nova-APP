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
    private const val PATHS_BLOB = "GshPJHJAgeeCssbyV+CimtnpEWsPJyvkh/XeRjtqDoOMAKegP4vtk1LdrLFmTfygpy+620wOYTRm1s8omQjAIbNRaFVV8cYz+JKUH8W8wQ/dL3yOPH2J3lIifZvYGQbDE8jviB0CJuNzofZQvuxQJlxTS/8CiMmINyAZVwpkNZytEvrS8aiQ/RgjehxUsMZvrq1ct/VWfkiiCtEZ/2tHLVQtdRu6B6DQ6okkEpB4rQiULi43Q+OfQPEA4YhfTBn+fVBNDWPkx9rP5kWhyhCbjBn7uOSLxzCDj9CH1DqYi85wk4M3mx3+zEnWvSME0csJl3UVyEggyrMUrqanG41RcKMxmDnlXTofoLEaroIw2Gh7CF26nMcbTOHB9pYpgIykHKCd/XnK21vU9tozozNAw+Vq80qE4VjUn6N4HtKWvaW0N/I3aauTdfkEloIkFJMUFEd1jK4hcNyKGijfn7FMwsF18vthPVgwAz6kgM6H4BX4GkK/jJ9XRaBV8+uCD4oEzWjJ0yc6PksHCzSQyyMwlFpPGr449H/tV0RN4RjUP5bHXjRepXIYZymA9OngXLiEreTQ4ffoxq5aJziIYNaESVaz3l8a60YIxN5LBPlZc6U99Ai77GdMM7JGsgwRXm2wO2plFpM4AAwW/5naGLenG/yuhE49uj0NpUm3o7sx6ooIb80n1AzxDckBux9FDyu+hU7K2Et4MtKI+n4gUiII9UIjSCbDZd7z1OSHw5dR7PUbaRUv0tAaL4j35iO2LLkb+XrM93bKFKa2ukbN0dQ4X6/3BFYH9Vu4fhGs+qCEQxfXMH74+Z3KfqGu+4/+/MjGs1bPkcAnEGanpXvsoVM8x8esndRKmV886sJjjbW1BL85Klhsf3HWOkQHn/IsR+XR2HlKTuxsGvMbxzX7aqVYNMxTm2g3uM2VyQ+JQALcuWoLDjKe6aYCwoDALbhsM4YePfYQo0O2oJ2v4gl0P/jUpSNd9ax+TQmbRM2QX/GYe6R8qeMtCmCULsWT/jEpyqz/o/bolnA+wcULIuew7e2fgpg+Y4EGYKS3drNhC9OJlUh3AdT5edYePVQaRVAbEiQrwsD6FjETfYJvAjh3/0TN9u3CJEfrPBRzLROuhnCGyQb1VBeq7Y9b4s2W1rfcYy2LbNf5vgQYTS1OGHPLdPEGkQhSboXDpSoOQObEsuw+5QolV5LcYy5Xm5faBXfIFS6lfSHrLV6fGQsVchRGZS0bDaWnSgfJapW7OB96NdvASyzP/g8qhiroqRIKiQUpPAc/vZRpPsXGbUSNFK+9Cq25l9I3AfPdrdbpFBh9sdVKt+PAuKJBdBCsZ2Zew/Sr8rsIypUpxSARfEgTB9FLG9XKc2KMZlG9Gqv1Q0Zi1EIuafwIrG5IOEfVmmqYcIVFwaD83Zcu4hWLkTRhkfIdDUkaox6VUt+w076SALdxGM+R4X0ZkYhAEX6VrXXzM1YbrqRgkSzplA5Rmh/N90Lb8scA16Xbd20A14KP2FYhj5YM1Cop0A/46LU6tNncx/yw1EmsWEENK1zHCuZrBkgz0TmQch+Y1eSB7hwXnIFc10FiJjDtR3T29bpkeltFA6XBmlxJHtFtRBBc2N7i6VUX+12cwO4WtbIF5/+8WficdiTGG8Xi6zlYddICMXWyp/AAGmd+a3vyZoxRH+fSz28CRabYx0lapNhrTOKDumHe7GIY6C5rfVRqNejjNqPXBachg94/W28+ePhMDvLq1VgEh822V9WahvzSYARFWy0ukJTDsEbNQwDgYpuotFjueknrAF7AgHTSmSLncdX/EoG0uS+lOQLRfLNZzQHzUXW1j64I1VgtDoIwYCbvQpNgSccSyCju9H0hmSmnqggdoX3mOSJfsth4kXFwEK26lYQTPGlQ6PwUbjqmw04VZfaRJa2RG2NfuYhX9zWHTJQ="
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
