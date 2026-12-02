package com.mysunrise.mobile.goals

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

internal class GoalStore(context: Context) {
    private val file = context.filesDir.toPath().resolve("miru-goals-v1.json")

    fun read(): GoalTree? = if (Files.notExists(file)) null else decodeGoals(String(Files.readAllBytes(file), Charsets.UTF_8))

    fun write(tree: GoalTree) {
        val temp = Files.createTempFile(file.parent, "goals-", ".tmp")
        try {
            FileOutputStream(temp.toFile()).use { out ->
                out.write(encodeGoals(tree).toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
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
