package com.web4cause.offlineai

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persists multiple mind maps locally inside app-private filesDir/mind_maps.json.
 */
object MindMapStorage {
    private const val FILE_NAME = "mind_maps.json"

    fun loadAll(filesDir: File): MutableList<MindMapDocument> = runCatching {
        val file = File(filesDir, FILE_NAME)
        if (!file.exists()) return mutableListOf()
        val arr = JSONArray(file.readText(Charsets.UTF_8))
        val out = mutableListOf<MindMapDocument>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val rootObj = obj.optJSONObject("root") ?: continue
            out.add(
                MindMapDocument(
                    id = obj.optString("id"),
                    title = obj.optString("title", "Mind Map"),
                    root = decodeNode(rootObj),
                    updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                )
            )
        }
        out.sortedByDescending { it.updatedAt }.toMutableList()
    }.getOrDefault(mutableListOf())

    fun saveOrUpdate(filesDir: File, doc: MindMapDocument) {
        doc.updatedAt = System.currentTimeMillis()
        val list = loadAll(filesDir)
        val idx = list.indexOfFirst { it.id == doc.id }
        if (idx >= 0) {
            list[idx] = doc
        } else {
            list.add(0, doc)
        }
        writeAll(filesDir, list)
    }

    fun delete(filesDir: File, docId: String) {
        val list = loadAll(filesDir)
        list.removeAll { it.id == docId }
        writeAll(filesDir, list)
    }

    private fun writeAll(filesDir: File, list: List<MindMapDocument>) {
        runCatching {
            val file = File(filesDir, FILE_NAME)
            val temp = File(filesDir, "$FILE_NAME.tmp")
            val arr = JSONArray()
            for (doc in list) {
                arr.put(
                    JSONObject()
                        .put("id", doc.id)
                        .put("title", doc.title)
                        .put("updatedAt", doc.updatedAt)
                        .put("root", encodeNode(doc.root))
                )
            }
            temp.writeText(arr.toString(), Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                if (file.exists()) file.delete()
                temp.renameTo(file)
            }
        }
    }

    private fun encodeNode(node: MindNode): JSONObject {
        val childArr = JSONArray()
        for (child in node.children) {
            childArr.put(encodeNode(child))
        }
        return JSONObject()
            .put("id", node.id)
            .put("label", node.label)
            .put("children", childArr)
    }

    private fun decodeNode(obj: JSONObject): MindNode {
        val children = mutableListOf<MindNode>()
        val childArr = obj.optJSONArray("children")
        if (childArr != null) {
            for (i in 0 until childArr.length()) {
                val c = childArr.optJSONObject(i) ?: continue
                children.add(decodeNode(c))
            }
        }
        return MindNode(
            id = obj.optString("id"),
            label = obj.optString("label", "Node"),
            children = children
        )
    }
}
