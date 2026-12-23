package com.bompotis.etesian.glance.ai

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle

/**
 * What Glance kept of the assistant, for Etesian Messaging to bring over once ([ChatExport], docs/ai-chats-contract.md).
 * The assistant itself is in Messaging now: of this provider's earlier contract (reading and running the chats) only
 * `enabled` still answers, with false, and the two export reads. Keys leave Glance only through the export, and only
 * to a caller holding the AI_CHATS permission (signature|preinstalled: apps signed as Glance is, and the ROM's own).
 */
class ChatsProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.bompotis.etesian.glance.ai.chats"
        const val PERMISSION = "com.bompotis.etesian.glance.permission.AI_CHATS"
    }

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        // checked here: a call passes no read or write check of its own
        ctx.enforceCallingPermission(PERMISSION, "Glance's AI settings")
        return when (method) {
            // Glance runs no chats any more: an app made for the earlier contract shows nothing of them
            "enabled" -> Bundle().apply { putBoolean("enabled", false) }
            ChatExport.CONFIG -> Bundle().apply { putString("config", ChatExport.config(ctx)) }
            else -> null
        }
    }

    /**
     * The chats for Etesian Messaging's one-time import (`content://<authority>/export_chats`, read-only): one chat a
     * line ([ChatExport.chat]), oldest first, through a pipe: chats can be larger than a binder call carries. A reliable
     * pipe: the reader learns at the end whether every chat was written.
     */
    override fun openFile(uri: Uri, mode: String): android.os.ParcelFileDescriptor {
        val ctx = context ?: throw java.io.FileNotFoundException()
        ctx.enforceCallingPermission(PERMISSION, "Glance's AI chats")
        if (uri.pathSegments != listOf(ChatExport.CHATS) || mode != "r") throw java.io.FileNotFoundException("No such file: $uri ($mode)")
        val pipe = android.os.ParcelFileDescriptor.createReliablePipe()
        val app = ctx.applicationContext
        Thread({
            val end = pipe[1]
            runCatching {
                android.os.ParcelFileDescriptor.AutoCloseOutputStream(end).bufferedWriter(Charsets.UTF_8).use { w ->
                    ChatExport.chats(app) { line -> w.write(line); w.write("\n") }
                }
            }.onFailure { runCatching { end.closeWithError(it.message ?: "The chats could not be written") } }
        }, "glance-chat-export").start()
        return pipe[0]
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}
