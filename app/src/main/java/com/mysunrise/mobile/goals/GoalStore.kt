package com.mysunrise.mobile.goals

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

internal class GoalStore(private val file: Path) {
    constructor(context: Context) : this(context.filesDir.toPath().resolve("miru-goals-v1.json"))

    fun read(): GoalTree? = synchronized(lock) { readFile() }

    fun write(expected: GoalTree?, tree: GoalTree) = synchronized(lock) {
        check(readFile()?.snapshot() == expected?.snapshot()) { "Goal changed" }
        writeFile(tree, scheduleReceipts())
    }

    fun completeAction(id: String, scheduleId: String? = null): Boolean = synchronized(lock) {
        val current = readFile() ?: return@synchronized false
        val receipts = scheduleReceipts()
        if (scheduleId != null && scheduleId in receipts) return@synchronized true
        val node = current.action(id) ?: return@synchronized false
        if (node.ownProgress < 100 || scheduleId != null) {
            writeFile(current.update(node.copy(ownProgress = 100)), if (scheduleId == null) receipts else receipts + scheduleId)
        }
        true
    }

    private fun scheduleReceipts(): Set<String> {
        if (Files.notExists(file)) return emptySet()
        val rows = JSONObject(String(Files.readAllBytes(file), Charsets.UTF_8))
            .optJSONArray("completedFromSchedule") ?: return emptySet()
        return List(rows.length()) { rows.getString(it) }.toSet()
    }

    private fun readFile(): GoalTree? =
        if (Files.notExists(file)) null else decodeGoals(String(Files.readAllBytes(file), Charsets.UTF_8))

    private fun writeFile(tree: GoalTree, receipts: Set<String>) {
        val temp = Files.createTempFile(file.parent, "goals-", ".tmp")
        try {
            FileOutputStream(temp.toFile()).use { out ->
                val json = JSONObject(encodeGoals(tree))
                if (receipts.isNotEmpty()) json.put("completedFromSchedule", JSONArray(receipts.sorted()))
                out.write(json.toString().toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private companion object {
        val lock = Any()
    }
}

internal fun encodeGoals(tree: GoalTree): String {
    val entries = JSONArray()
    tree.snapshot().forEach { node ->
        entries.put(JSONObject().put("id", node.id).put("parent", node.parentId ?: JSONObject.NULL)
            .put("title", node.title).put("type", node.type.name).put("progress", node.ownProgress)
            .put("visibility", node.share.visibility.name).put("publicProgress", node.share.progress ?: JSONObject.NULL)
            .put("publicTitle", node.share.title ?: JSONObject.NULL))
    }
    return JSONObject().put("version", 1).put("goals", entries).toString()
}

internal fun decodeGoals(value: String): GoalTree {
    val data = JSONObject(value)
    require(data.getInt("version") == 1)
    val rows = data.getJSONArray("goals")
    require(rows.length() in 1..GoalTree.MAX_NODES)
    return GoalTree(List(rows.length()) { index ->
        val item = rows.getJSONObject(index)
        GoalNode(item.getString("id"), item.nullableString("parent"), item.getString("title"),
            GoalType.valueOf(item.getString("type")), item.getInt("progress"),
            ShareChoice(Visibility.valueOf(item.getString("visibility")),
                if (item.isNull("publicProgress")) null else item.getInt("publicProgress"),
                item.nullableString("publicTitle")))
    })
}

private fun JSONObject.nullableString(name: String) = if (isNull(name)) null else getString(name)
