package dev.backseat.android.feature.approvals

import dev.backseat.android.data.PendingApproval

/**
 * 一条高风险规则的命中结果。
 *
 * @property rule 规则名（用于界面展示，例如 "rm -rf"）。
 * @property matchedText 审批内容里实际命中的原文片段（保留原始大小写）。
 */
data class RiskHit(
    val rule: String,
    val matchedText: String,
)

/**
 * 审批内容的高风险识别，仅用于界面警示，不影响 `/api/approval` 的决策与任何权限。
 *
 * 规则对齐 iPhone 端 Backseat 的高风险提示（rm -rf、rm -fr、git push、--force、reset --hard、
 * drop table、sudo、git clean），并补充了部分破坏性命令：chmod -R、mkfs、写入 /dev 设备、
 * kubectl delete、terraform apply / destroy、drop database。
 *
 * 所有规则大小写不敏感，命令与参数之间允许任意空白（含换行）。写入 `/dev/null`、`/dev/stdout`
 * 等常见无害重定向不会命中。纯 Kotlin 实现，不依赖 Android，可直接在 JVM 单测里验证。
 */
object ApprovalRisk {
    /** 高风险卡片上的警示标题。 */
    const val WARNING_TITLE: String = "高风险操作，请确认后再允许"

    private val FLAGS = setOf(RegexOption.IGNORE_CASE)

    private data class Rule(val label: String, val pattern: Regex)

    // 同一个 label 可有多条规则（例如 rm -rf 的多种写法）；scan() 按 label 去重，只保留第一次命中的那条。
    private val rules: List<Rule> = listOf(
        // rm 短选项（允许前面带其它短选项，如 rm -v -rf）：rm -rf / rm -fr / rm -Rf / rm -v -rf ...
        Rule(
            label = "rm -rf",
            pattern = Regex(
                """\brm\s+(?:-[A-Za-z]+\s+)*-[A-Za-z]*(?:r[A-Za-z]*f|f[A-Za-z]*r)[A-Za-z]*\b""",
                FLAGS,
            ),
        ),
        // rm 分开的短选项（r 与 f 不在同一个参数里）：rm -r -f / rm -f -r / rm -v -r -f ...
        Rule(
            label = "rm -rf",
            pattern = Regex(
                """\brm\s+(?:-[A-Za-z]+\s+)*-[A-Za-z]*r[A-Za-z]*\s+(?:-[A-Za-z]+\s+)*-[A-Za-z]*f[A-Za-z]*\b|\brm\s+(?:-[A-Za-z]+\s+)*-[A-Za-z]*f[A-Za-z]*\s+(?:-[A-Za-z]+\s+)*-[A-Za-z]*r[A-Za-z]*\b""",
                FLAGS,
            ),
        ),
        // rm 长选项：rm --recursive --force ...
        Rule(
            label = "rm -rf",
            pattern = Regex(
                """\brm\b[^\n]*--recursive\b[^\n]*--force\b|\brm\b[^\n]*--force\b[^\n]*--recursive\b""",
                FLAGS,
            ),
        ),
        Rule(label = "git push", pattern = Regex("""\bgit\s+push\b""", FLAGS)),
        Rule(label = "--force", pattern = Regex("""--force\b""", FLAGS)),
        Rule(label = "reset --hard", pattern = Regex("""\breset\s+--hard\b""", FLAGS)),
        Rule(label = "drop table", pattern = Regex("""\bdrop\s+table\b""", FLAGS)),
        Rule(label = "drop database", pattern = Regex("""\bdrop\s+database\b""", FLAGS)),
        Rule(label = "sudo", pattern = Regex("""\bsudo\b""", FLAGS)),
        Rule(label = "git clean", pattern = Regex("""\bgit\s+clean\b""", FLAGS)),
        Rule(
            label = "chmod -R",
            pattern = Regex("""\bchmod\s+(?:-[A-Za-z]*R[A-Za-z]*|--recursive)\b""", FLAGS),
        ),
        Rule(label = "mkfs", pattern = Regex("""\bmkfs(?:\.[A-Za-z0-9]+)?\b""", FLAGS)),
        // 写入 /dev 下的设备文件；排除常见的无害目标（/dev/null、stderr、stdout、tty、stdin、zero、fd/）。
        Rule(
            label = "> /dev/",
            pattern = Regex(
                """>\s*/dev/(?!null\b|zero\b|stderr\b|stdout\b|stdin\b|tty\b|fd/)[A-Za-z0-9_./-]+""",
                FLAGS,
            ),
        ),
        Rule(label = "kubectl delete", pattern = Regex("""\bkubectl\s+delete\b""", FLAGS)),
        Rule(label = "terraform apply", pattern = Regex("""\bterraform\s+apply\b""", FLAGS)),
        Rule(label = "terraform destroy", pattern = Regex("""\bterraform\s+destroy\b""", FLAGS)),
    )

    /**
     * 扫描一段文本（命令 / 参数 / 文件路径），按规则顺序返回去重后的命中项；没有命中返回空列表。
     */
    fun scan(text: String): List<RiskHit> {
        if (text.isBlank()) return emptyList()
        val hits = LinkedHashMap<String, RiskHit>()
        for (rule in rules) {
            if (hits.containsKey(rule.label)) continue
            val match = rule.pattern.find(text) ?: continue
            hits[rule.label] = RiskHit(rule = rule.label, matchedText = match.value)
        }
        return hits.values.toList()
    }

    /**
     * 审批卡片用：分别扫描 `title` 与 `detail` 并合并结果（避免跨字段误匹配，如标题末尾的 "rm"
     * 与详情开头的 "-rf" 拼在一起）。同一个规则只展示一次。
     */
    fun scanApproval(approval: PendingApproval): List<RiskHit> {
        val hits = LinkedHashMap<String, RiskHit>()
        for (hit in scan(approval.title) + scan(approval.detail)) {
            hits.putIfAbsent(hit.rule, hit)
        }
        return hits.values.toList()
    }

    /** 文本中是否存在任意一条高风险规则。 */
    fun isHighRisk(text: String): Boolean = rules.any { it.pattern.containsMatchIn(text) }
}
