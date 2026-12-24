package dev.backseat.android.feature.approvals

import dev.backseat.android.data.PendingApproval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ApprovalRisk 是纯 Kotlin 的静态规则匹配：这里锁定“该警示的命中、普通命令不误报”。
 * 规则对齐 iOS 端的高风险提示，并覆盖 Android 端补充的破坏性命令。
 */
class ApprovalRiskTest {
    private fun rules(text: String): List<String> = ApprovalRisk.scan(text).map { it.rule }

    private fun assertHit(text: String, rule: String) {
        val hits = rules(text)
        assertTrue("期望命中 [$rule]，实际 $hits，文本：$text", rule in hits)
        assertTrue("isHighRisk 应与 scan 一致：$text", ApprovalRisk.isHighRisk(text))
    }

    private fun assertSafe(text: String) {
        val hits = rules(text)
        assertTrue("不应命中任何规则，实际 $hits，文本：$text", hits.isEmpty())
        assertFalse("isHighRisk 应为 false：$text", ApprovalRisk.isHighRisk(text))
    }

    private fun approval(title: String, detail: String) = PendingApproval(
        id = "approval-1",
        tool = "Bash",
        title = title,
        detail = detail,
        project = "Backseat",
    )

    // ---------------------------------------------------------------- rm -rf

    @Test
    fun `rm recursive plus force short options are detected`() {
        val variants = listOf(
            "rm -rf /tmp/build",
            "rm -fr build",
            "rm -Rf node_modules",
            "rm -v -rf /tmp/cache",
            "rm -r -f build",
            "rm -f -r build",
            "rm -rvf /tmp/x",
            "RM -RF /tmp/x",
            "rm -r\n  -f build",
            "rm   -RF   /tmp/x",
        )
        variants.forEach { text ->
            assertEquals("$text 应只命中 rm -rf（按 label 去重）", listOf("rm -rf"), rules(text))
            assertTrue("isHighRisk 应与 scan 一致：$text", ApprovalRisk.isHighRisk(text))
        }
    }

    @Test
    fun `rm long options are detected as rm -rf and literal force is flagged too`() {
        val variants = listOf(
            "rm --recursive --force dir",
            "rm --force --recursive dir",
        )
        variants.forEach { text ->
            assertHit(text, "rm -rf")
            assertHit(text, "--force")
            // 规则表里 --force 排在 rm -rf 之后，所以顺序固定。
            assertEquals(listOf("rm -rf", "--force"), rules(text))
        }
    }

    @Test
    fun `matchedText keeps the original casing and matched span`() {
        val hit = ApprovalRisk.scan("SUDO reboot").single()
        assertEquals("sudo", hit.rule)
        assertEquals("SUDO", hit.matchedText)

        val rmHit = ApprovalRisk.scan("cd /tmp && rm -v -rf ./build").single()
        assertEquals("rm -rf", rmHit.rule)
        assertEquals("rm -v -rf", rmHit.matchedText)
    }

    // ---------------------------------------------------------------- iOS rules

    @Test
    fun `core iOS rules are detected case insensitively`() {
        listOf(
            "git push origin main" to "git push",
            "Git Push --force origin main" to "git push",
            "git push --force origin main" to "--force",
            "git reset --hard HEAD~1" to "reset --hard",
            "git clean -fdx" to "git clean",
            "psql -c 'DROP TABLE users'" to "drop table",
            "mysql -e 'drop database prod'" to "drop database",
            "sudo apt install jq" to "sudo",
            "echo ok && SUDO reboot" to "sudo",
        ).forEach { (text, rule) -> assertHit(text, rule) }
    }

    // ---------------------------------------------------------------- Android extra rules

    @Test
    fun `extended destructive command rules are detected`() {
        listOf(
            "chmod -R 777 /var/www" to "chmod -R",
            "chmod -Rv 755 scripts" to "chmod -R",
            "chmod --recursive 755 scripts" to "chmod -R",
            "mkfs /dev/sdb1" to "mkfs",
            "mkfs.ext4 /dev/sdb1" to "mkfs",
            "mkfs -t ext4 /dev/sdb1" to "mkfs",
            "cat image.iso > /dev/sdb" to "> /dev/",
            "echo x >> /dev/sda1" to "> /dev/",
            "kubectl delete deployment api" to "kubectl delete",
            "terraform apply -auto-approve" to "terraform apply",
            "terraform destroy" to "terraform destroy",
        ).forEach { (text, rule) -> assertHit(text, rule) }
    }

    // ---------------------------------------------------------------- no false positives

    @Test
    fun `ordinary development commands do not raise an alert`() {
        listOf(
            "ls -la",
            "echo hello",
            "git status",
            "git log --oneline -5",
            "git diff --stat",
            "git commit -m 'handle push notifications'",
            "rm temp.log",
            "rm -f temp.log",
            "rm -r build",
            "rm --recursive build",
            "cp -r src dst",
            "confirm -rf cleanup",
            "firm -rf something",
            "a legit push request",
            "git reset --soft HEAD~1",
            "git reset --mixed HEAD",
            "git pushover is not allowed",
            "drop tablespace users",
            "dropdown table",
            "cat /etc/sudoers",
            "pseudo code",
            "grep -rn 'foo' .",
            "chmod 755 deploy.sh",
            "chmod -v 755 deploy.sh",
            "mke2fs -t ext4 /dev/sdb1",
            "kubectl get pods",
            "terraform plan",
            "python3 -m http.server 8787",
        ).forEach { assertSafe(it) }
    }

    @Test
    fun `redirecting to common harmless dev targets is not flagged`() {
        listOf(
            "cat build.log > /dev/null",
            "make 2>/dev/null",
            "make &> /dev/null",
            "cat out > /dev/stdout",
            "cat err > /dev/stderr",
            "cat input > /dev/tty",
            "cat input > /dev/fd/2",
            "cat input > /dev/stdin",
            "cat input > /dev/zero",
            "printf 'x' > ./output.txt",
            "cat input 2>&1 | tee build.log",
        ).forEach { assertSafe(it) }
    }

    // ---------------------------------------------------------------- aggregation

    @Test
    fun `scan deduplicates by rule label and keeps rule order`() {
        val hits = ApprovalRisk.scan("rm -rf a\nrm -fr b\nSUDO reboot\ngit push --force")
        assertEquals(listOf("rm -rf", "git push", "--force", "sudo"), hits.map { it.rule })
        assertEquals("rm -rf", hits.first().matchedText)
        assertEquals("SUDO", hits.last().matchedText)

        // 同一规则重复出现只保留第一次命中。
        val repeated = ApprovalRisk.scan("sudo ls && sudo reboot")
        assertEquals(1, repeated.size)
        assertEquals("sudo", repeated.single().rule)
    }

    @Test
    fun `blank text never raises an alert`() {
        listOf("", "   ", "\n\t \n").forEach { text ->
            assertTrue(ApprovalRisk.scan(text).isEmpty())
            assertFalse(ApprovalRisk.isHighRisk(text))
        }
    }

    @Test
    fun `scanApproval merges title and detail in title first order`() {
        val hits = ApprovalRisk.scanApproval(approval("git push --force", "rm -rf build && sudo rm -rf /"))
        assertEquals(listOf("git push", "--force", "rm -rf", "sudo"), hits.map { it.rule })
        assertEquals("git push", hits.first().matchedText)
    }

    @Test
    fun `scanApproval never matches a rule across the title and detail boundary`() {
        assertTrue(ApprovalRisk.scanApproval(approval("rm", "-rf /tmp/x")).isEmpty())
        assertTrue(ApprovalRisk.scanApproval(approval("git", "push origin main")).isEmpty())
        assertTrue(ApprovalRisk.scanApproval(approval("--for", "ce everything")).isEmpty())
    }

    @Test
    fun `scanApproval shows each rule only once`() {
        val hits = ApprovalRisk.scanApproval(approval("sudo ls", "sudo rm -rf /tmp"))
        assertEquals(listOf("sudo", "rm -rf"), hits.map { it.rule })
        assertEquals(1, hits.count { it.rule == "sudo" })
        assertEquals("sudo", hits.first { it.rule == "sudo" }.matchedText)

        val empty = ApprovalRisk.scanApproval(approval(" ", "\n"))
        assertTrue(empty.isEmpty())
    }

    @Test
    fun `warning title stays non blank`() {
        assertTrue(ApprovalRisk.WARNING_TITLE.isNotBlank())
    }
}
