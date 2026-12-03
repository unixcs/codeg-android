package app.codeg.android.core.model

import kotlinx.serialization.Serializable

/**
 * A conversation tag (Rust `ConversationTagDetail`). [folderId] is its scope: null for a global
 * tag, otherwise the ROOT folder whose conversations (worktrees included) it is offered on. A
 * tag's scope never changes. [color] is always a normalized lowercase `#rrggbb`.
 * 批v203 (D6): ported from official v1.3.0 — the server (0.47+) stores tags and already
 * populates `tag_ids` on every conversation summary.
 */
@Serializable
data class ConversationTag(
    val id: Int,
    val folderId: Int? = null,
    val name: String,
    val color: String,
    val sortOrder: Int = 0,
)
