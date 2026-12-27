package dev.wboat.betterinputbox

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Only the journal uses a shifted date. Calendar events and alarms always use real instants. */
fun diaryDate(millis: Long, hour: Int, zone: ZoneId = ZoneId.systemDefault()): LocalDate {
    val time = Instant.ofEpochMilli(millis).atZone(zone)
    val date = time.toLocalDate()
    val boundary = date.atTime(hour, 0).atZone(zone).toInstant()
    return if (time.toInstant() < boundary) date.minusDays(1) else date
}

fun nextBoundary(millis: Long, hour: Int, zone: ZoneId = ZoneId.systemDefault()): Long =
    diaryDate(millis, hour, zone).plusDays(1).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

enum class Topic(val label: String) {
    WORDS("简写事项"), LINK("链接与入口"), TECH("技术与工具"), STUDY("学习与考试"),
    DIARY("心情与关系"), BOOK("阅读与创作"), LIFE("生活与健康"), PRIVATE("凭证与身份"),
    OTHER("随记"), CHAT("聊天与草稿"), CAMPUS("校园与项目"), QUESTION("问题")
}

object Rules {
    val hints = mapOf("快递" to "取快递", "电话" to "给家里打电话", "洗" to "洗澡", "睡" to "早点睡",
        "吃" to "吃饭", "印" to "打印资料", "学" to "学习", "药" to "吃药", "电" to "充电", "回" to "回消息")
    private val token = Regex("[\\p{IsHan}]{1,2}")
    private val separator = Regex("[ \\t、，,；;]+")
    private val speech = Regex("我|你|他|她|说|问|答|曰|写道|已经|了|吗|呢|吧|刚才|刚刚|正在|今天|明天|昨天|但是|不过|想要|可以|请|要去|还有|刚洗|完了|这是|好的|谢谢|你好|加油|晚安|早安|再见")
    private val secret = Regex("(?i)(?:sk|pk|ghp|gho|github_pat|AKIA)[-_]?[A-Za-z0-9_-]{12,}|(?:api[ _-]?key|secret|bearer|password|token|密码|卡密|密钥|验证码|取件码|身份证|银行卡|提取码|口令|学号|手机号)[\\s:：=是为]*\\S+|(?<![0-9])[0-9][0-9 -]{9,}[0-9xX](?![0-9])|[\\w.+-]+@[\\w.-]+\\.[a-z]{2,}|^[0-9]{4,9}$|[a-zA-Z0-9_-]{32,}")
    fun sensitive(text: String) = secret.containsMatchIn(text.trim())

    // Never search for a known keyword inside a sentence. Validate every segment first.
    fun split(text: String, known: Set<String> = emptySet()): List<String>? {
        val s = text.trim()
        if (s.isEmpty() || s.length > 160 || s.contains('\n') || s.contains('\r')) return null
        val words = s.split(separator)
        if (words.size > 32 || words.any { it.isEmpty() || !token.matches(it) }) return null
        if (words.size == 1) {
            return words.takeIf { s.length == 1 || s in known || s in hints || !speech.containsMatchIn(s) }
        }
        if (words.any { it.length > 1 && it !in known && speech.containsMatchIn(it) }) return null
        if (words.any { it in listOf("我", "你", "他", "她", "说", "问", "是", "在", "和", "的", "还", "要", "去", "请", "了", "吗", "也") }) return null
        return words
    }

    private val topics = listOf(
        Topic.LINK to Regex("(?i)^(?:(?:https?|weixin|magnet|mp|ftp)[:：]|#小程序|(?:[a-z0-9-]+\\.)+[a-z]{2,}(?:/|$))"),
        Topic.DIARY to Regex("心情|感受|难过|焦虑|开心|想念|害怕|失眠|孤独|烦恼|喜欢你|好累|抑郁|日记"),
        Topic.STUDY to Regex("考试|期末|期中|复习|课程|讲义|课件|试题|作业|绩点|升学|论文|选课|考研|课表|上课"),
        Topic.CAMPUS to Regex("报名|社团|竞赛|会议|项目|答辩|通知|交材料|实习|面试|招聘|学生会|学院|志愿者"),
        Topic.TECH to Regex("(?i)代码|开源|技术|提示词|模型|软件|程序|系统|部署|接口|设计稿|素材|配置|教程|插件|```|github|android|python|\\bAI\\b|\\bAPI\\b|https?://|\\.(zip|apk|js|kt)$"),
        Topic.BOOK to Regex("阅读|摘录|读书|书单|小说|诗歌|书名|文案|灵感|作者|散文|《.+》|\\.epub$"),
        Topic.LIFE to Regex("生活|健康|快递|退款|订单|吃饭|洗澡|症状|医院|车票|消费|路线|住宿|宿舍|到达|旅行|天气|取件"),
        Topic.CHAT to Regex("聊天记录|准备发|拟发|发给|对话|回复|<msg>|[他她]说"),
        Topic.QUESTION to Regex("[?？]|怎么|为什么|谁能|如何|帮我查|是什么")
    )
    fun classify(text: String): Topic = if (sensitive(text)) Topic.PRIVATE else
        topics.firstOrNull { it.second.containsMatchIn(text.trim()) }?.first ?: Topic.OTHER
}
