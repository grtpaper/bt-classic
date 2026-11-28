package com.example.notifybridgeclassic

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One notification. [id] only grows, so the e-reader can tell which ones it already has. */
data class Message(val id: Long, val app: String, val title: String, val text: String, val time: Long, val source: String = "") {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("app", app.take(60))
        .put("title", title.take(120))
        .put("text", text.take(600))
        .put("t", time)
        .put("src", source.take(60))

    companion object {
        fun parse(line: String): Message? = try {
            val o = JSONObject(line)
            Message(o.optLong("id"), o.optString("app"), o.optString("title"), o.optString("text"), o.optLong("t"), o.optString("src"))
        } catch (e: Exception) {
            null
        }
    }
}

private fun parseList(raw: String?): List<Message> {
    if (raw == null) return emptyList()
    return try {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { Message.parse(arr.getJSONObject(it).toString()) }
    } catch (e: Exception) {
        emptyList()
    }
}

private fun listToJson(list: List<Message>): String {
    val arr = JSONArray()
    for (m in list) arr.put(m.toJson())
    return arr.toString()
}

private fun store(c: Context) =
    c.applicationContext.getSharedPreferences("notifybridge_classic", Context.MODE_PRIVATE)

/** Settings stored on this device. */
class Prefs(context: Context) {
    companion object {
        const val PHONE = "phone"
        const val READER = "reader"
    }

    private val p = store(context)

    var mode: String?
        get() = p.getString("mode", null)
        set(v) {
            p.edit().putString("mode", v).apply()
        }

    var running: Boolean
        get() = p.getBoolean("running", false)
        set(v) {
            p.edit().putBoolean("running", v).apply()
        }

    /** Phone: package names whose notifications are kept for the e-reader. */
    var allowed: Set<String>
        get() = HashSet(p.getStringSet("allowed", emptySet()) ?: emptySet())
        set(v) {
            p.edit().putStringSet("allowed", HashSet(v)).apply()
        }

    /** Phone: if false, only the app name and title are kept, not the message text. */
    var includeText: Boolean
        get() = p.getBoolean("includeText", true)
        set(v) {
            p.edit().putBoolean("includeText", v).apply()
        }

    /** E-reader: the paired phones to pull from. */
    var peers: List<Peer>
        get() {
            val raw = p.getString("peers", null)
            if (raw == null) {
                // Older version: a single saved phone.
                val address = p.getString("peerAddress", null) ?: return emptyList()
                return listOf(Peer(address, p.getString("peerName", null) ?: address))
            }
            return try {
                val arr = JSONArray(raw)
                (0 until arr.length()).map {
                    val o = arr.getJSONObject(it)
                    Peer(o.getString("a"), o.getString("n"))
                }
            } catch (e: Exception) {
                emptyList()
            }
        }
        set(v) {
            val arr = JSONArray()
            for (x in v) arr.put(JSONObject().put("a", x.address).put("n", x.name))
            p.edit().putString("peers", arr.toString()).apply()
        }

    /** E-reader: the newest message id already received from the phone with this address. */
    fun lastId(address: String): Long = when {
        p.contains("lastId_$address") -> p.getLong("lastId_$address", 0L)
        address == p.getString("peerAddress", null) -> p.getLong("lastId", 0L)
        else -> 0L
    }

    fun setLastId(address: String, id: Long) {
        p.edit().putLong("lastId_$address", id).apply()
    }
}

data class Peer(val address: String, val name: String)

/** Phone: notifications waiting for the e-reader. Kept on disk until the e-reader confirms them. */
object Queue {
    private const val MAX = 300

    @Synchronized
    fun add(c: Context, app: String, title: String, text: String, time: Long) {
        val p = store(c)
        val id = maxOf(p.getLong("nextId", 0L), System.currentTimeMillis())
        val list = ArrayList(parseList(p.getString("queue", null)))
        list.add(Message(id, app, title, text, time))
        while (list.size > MAX) list.removeAt(0)
        p.edit().putLong("nextId", id + 1).putString("queue", listToJson(list)).apply()
    }

    @Synchronized
    fun all(c: Context): List<Message> = parseList(store(c).getString("queue", null))

    @Synchronized
    fun removeUpTo(c: Context, maxId: Long) {
        val p = store(c)
        val keep = parseList(p.getString("queue", null)).filter { it.id > maxId }
        p.edit().putString("queue", listToJson(keep)).apply()
    }
}

/** E-reader: everything received so far, newest first. */
object History {
    private const val MAX = 200

    @Volatile
    var version = 0
        private set

    @Synchronized
    fun add(c: Context, m: Message) {
        val p = store(c)
        val list = ArrayList(parseList(p.getString("history", null)))
        list.add(0, m)
        while (list.size > MAX) list.removeAt(list.size - 1)
        p.edit().putString("history", listToJson(list)).apply()
        version++
    }

    @Synchronized
    fun all(c: Context): List<Message> = parseList(store(c).getString("history", null))

    @Synchronized
    fun clear(c: Context) {
        store(c).edit().remove("history").apply()
        version++
    }
}

object Channels {
    const val STATUS = "status"
    const val INCOMING = "incoming"

    fun ensure(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(STATUS, "Bridge status", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(
            NotificationChannel(INCOMING, "Notifications from phone", NotificationManager.IMPORTANCE_HIGH)
        )
    }
}
