package dev.backseat.android.feature.inbox

import android.content.SharedPreferences
import dev.backseat.android.data.BackseatApi
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeSharedPreferences : SharedPreferences {
    private val map = LinkedHashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(map)
    override fun getString(key: String?, defValue: String?): String? = (map[key] as? String) ?: defValue
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
    override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = map.containsKey(key)
    override fun edit(): SharedPreferences.Editor = FakeEditor()
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    private inner class FakeEditor : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>()
        private var clear = false
        override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
        override fun putStringSet(key: String?, values: MutableSet<String>?) = this
        override fun putInt(key: String?, value: Int) = this
        override fun putLong(key: String?, value: Long) = this
        override fun putFloat(key: String?, value: Float) = this
        override fun putBoolean(key: String?, value: Boolean) = this
        override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean {
            apply()
            return true
        }
        override fun apply() {
            if (clear) map.clear()
            for ((k, v) in pending) {
                if (v == null) map.remove(k) else map[k] = v
            }
        }
    }
}

class InboxStoreAndSenderTest {

    @Test
    fun `encode and decode preserves SENT status insertedAt and sentAt`() {
        val items = listOf(
            InboxItem(id = "a", text = "idea 1", createdAt = 10L, insertedAt = 20L),
            InboxItem(id = "b", text = "idea 2", createdAt = 30L, status = InboxStatus.SENT, sentAt = 40L),
        )
        val decoded = InboxStore.decode(InboxStore.encode(items))
        assertEquals(items, decoded)
        assertTrue(decoded[0].isPending)
        assertTrue(decoded[0].isSendable)
        assertFalse(decoded[1].isPending)
        assertFalse(decoded[1].isSendable)
    }

    @Test
    fun `pendingCount excludes SENT and delete or clear supports undo restore`() {
        val store = InboxStore.create(FakeSharedPreferences())
        val a = (store.add("第一条灵感") as InboxAddResult.Added).item
        val b = (store.add("第二条灵感") as InboxAddResult.Added).item
        assertEquals(2, store.pendingCount)

        store.markSent(a.id, nowMs = 999L)
        assertEquals(1, store.pendingCount)
        assertEquals(2, store.count)

        val removedPending = store.clearPending()
        assertEquals(listOf(b.id), removedPending.map { it.id })
        assertEquals(0, store.pendingCount)
        assertEquals(1, store.count)

        val restored = store.restoreAll(removedPending)
        assertEquals(1, restored)
        assertEquals(1, store.pendingCount)
        assertEquals(2, store.count)

        assertTrue(store.remove(b.id))
        assertEquals(0, store.pendingCount)
        assertTrue(store.restore(b, index = 0))
        assertEquals(1, store.pendingCount)
    }

    @Test
    fun `insertOne keeps item pending sendOne archives to SENT and mergeInsertPending joins without submit`() = runBlocking {
        val recorded = mutableListOf<JSONObject>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val buf = Buffer()
                req.body?.writeTo(buf)
                recorded.add(JSONObject(buf.readUtf8()))
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"ok":true}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val store = InboxStore.create(FakeSharedPreferences())
        val sender = InboxSender(BackseatApi(client), store)
        val first = (store.add("灵感一") as InboxAddResult.Added).item
        Thread.sleep(5)
        val second = (store.add("灵感二") as InboxAddResult.Added).item

        // 填入 Mac：submit=false 且保留在待处理列表，记录 insertedAt
        val insertRes = sender.insertOne("127.0.0.1", 8787, "tok", first)
        assertEquals(InboxSendResult.Inserted, insertRes)
        assertEquals(false, recorded.last().getBoolean("submit"))
        assertEquals("灵感一", recorded.last().getString("text"))
        assertEquals(2, store.pendingCount)
        assertNotNull(store.items.value.first { it.id == first.id }.insertedAt)

        // 合并填入：按时间从旧到新以换行拼接，submit=false，绝不自动提交或删除
        val (mergedCount, mergeRes) = sender.mergeInsertPending("127.0.0.1", 8787, "tok")
        assertEquals(2, mergedCount)
        assertEquals(InboxSendResult.Inserted, mergeRes)
        assertEquals(false, recorded.last().getBoolean("submit"))
        assertEquals("灵感一\n灵感二", recorded.last().getString("text"))
        assertEquals(2, store.pendingCount)

        // 直接发送：submit=true 且转为 SENT 历史留档（不再计入 pendingCount）
        val sendRes = sender.sendOne("127.0.0.1", 8787, "tok", second)
        assertEquals(InboxSendResult.Sent, sendRes)
        assertEquals(true, recorded.last().getBoolean("submit"))
        assertEquals(1, store.pendingCount)
        val archived = store.items.value.first { it.id == second.id }
        assertEquals(InboxStatus.SENT, archived.status)
        assertNotNull(archived.sentAt)
    }

    @Test
    fun `insertOne failure marks item FAILED without deleting it`() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(500)
                    .message("Internal Server Error")
                    .body("""{"error":"boom"}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val store = InboxStore.create(FakeSharedPreferences())
        val sender = InboxSender(BackseatApi(client), store)
        val item = (store.add("保留我") as InboxAddResult.Added).item
        val res = sender.insertOne("127.0.0.1", 8787, "tok", item)
        assertTrue(res is InboxSendResult.Failed)
        assertEquals(1, store.pendingCount)
        val kept = store.items.value.first()
        assertEquals(InboxStatus.FAILED, kept.status)
        assertEquals("boom", kept.lastError)
        assertNull(kept.insertedAt)
    }
}
