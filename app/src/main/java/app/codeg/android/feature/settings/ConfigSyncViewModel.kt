package app.codeg.android.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.codeg.android.core.data.ServerRepository
import app.codeg.android.core.security.ConfigSyncCrypto
import app.codeg.android.core.security.ConfigSyncException
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.time.Instant
import javax.inject.Inject

/**
 * Double-phone config sync (batch v142): export / import of the server list.
 * Entirely local — no network, no server API, no file access; the payload
 * travels via the system clipboard only.
 *
 * fengx.76: the export is now PLAINTEXT JSON (servers live on private
 * Tailscale/Telnet networks unreachable from the internet, so the old
 * password-encryption round-trip was friction without a threat model). Both
 * sides pick which servers to export/import (all selected by default). Old
 * password-encrypted envelopes are still accepted: the import flow detects
 * `codeg-mobile-encrypted` and asks for the one-time password.
 */
@HiltViewModel
class ConfigSyncViewModel @Inject constructor(
    private val repository: ServerRepository,
) : ViewModel() {

    @Serializable
    data class PayloadServer(
        val server_id: String,
        val name: String,
        val base_url: String,
        val token: String,
        val visible: Boolean = true,
        val include_in_all: Boolean = true,
    )

    @Serializable
    data class Payload(
        val format: String = "codeg-mobile-config",
        val schema_version: Int = 1,
        val exported_at: String,
        val servers: List<PayloadServer>,
    )

    /** One server row in the export picker. A tokenless profile can't restore a
     *  connection, so it is listed but unselectable. */
    data class ExportCandidate(
        val id: String,
        val name: String,
        val baseUrl: String,
        val hasToken: Boolean,
    )

    data class ImportCandidate(
        val payload: PayloadServer,
        val existsLocally: Boolean,
        val localName: String?,
        /** Include in the import. Every row defaults to YES (fengx.76 owner
         *  decision: restoring the same list on another phone should just
         *  work); existing local servers are flagged "将覆盖本机" and can be
         *  unchecked individually. */
        val useImported: Boolean,
    )

    data class UiState(
        val exportBusy: Boolean = false,
        val exportError: String? = null,
        val exportText: String? = null,
        val exportCandidates: List<ExportCandidate>? = null,
        val exportSelected: Set<String> = emptySet(),
        val importBusy: Boolean = false,
        val importError: String? = null,
        /** The pasted text is an old encrypted envelope; show the one-time
         *  password field. */
        val importNeedsPassword: Boolean = false,
        val preview: List<ImportCandidate>? = null,
        val importResult: String? = null,
    )

    private val _ui = MutableStateFlow(UiState())
    val ui = _ui.asStateFlow()

    /** Guards [beginExport] against a stale load landing after a reset/reopen. */
    private var exportLoadSeq = 0

    /** Loads the server list for the export picker; complete entries default
     *  selected. Called when the export dialog opens. */
    fun beginExport() {
        exportLoadSeq += 1
        val seq = exportLoadSeq
        _ui.value = _ui.value.copy(
            exportCandidates = null,
            exportSelected = emptySet(),
            exportText = null,
            exportError = null,
        )
        viewModelScope.launch {
            try {
                val candidates = withContext(Dispatchers.Default) {
                    repository.profiles.first().map { p ->
                        ExportCandidate(p.id, p.name, p.baseUrl, repository.token(p.id) != null)
                    }
                }
                if (seq != exportLoadSeq) return@launch
                _ui.value = _ui.value.copy(
                    exportCandidates = candidates,
                    exportSelected = candidates.filter { it.hasToken }.map { it.id }.toSet(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (seq == exportLoadSeq) {
                    _ui.value = _ui.value.copy(exportCandidates = emptyList(), exportError = "读取设备列表失败")
                }
            }
        }
    }

    fun toggleExport(id: String) {
        val current = _ui.value
        val candidate = current.exportCandidates?.firstOrNull { it.id == id } ?: return
        if (!candidate.hasToken) return
        _ui.value = current.copy(
            exportSelected = if (id in current.exportSelected) current.exportSelected - id else current.exportSelected + id,
        )
    }

    /** Copies the picked servers to the clipboard as plaintext JSON. */
    fun export(selectedIds: Set<String>, onCopied: (String, Int) -> Unit = { _, _ -> }) {
        if (_ui.value.exportBusy) return
        if (selectedIds.isEmpty()) {
            _ui.value = _ui.value.copy(exportError = "请至少选择一台设备")
            return
        }
        _ui.value = _ui.value.copy(exportBusy = true, exportError = null, exportText = null)
        viewModelScope.launch {
            try {
                var skipped = 0
                val text = withContext(Dispatchers.Default) {
                    val all = repository.profiles.first()
                    val selected = all.filter { it.id in selectedIds }
                    val servers = selected.mapNotNull { profile ->
                        // A profile without a token can't restore a connection —
                        // export only complete entries.
                        repository.token(profile.id)?.let { token ->
                            PayloadServer(
                                server_id = profile.id, name = profile.name,
                                base_url = profile.baseUrl, token = token,
                                visible = profile.visible, include_in_all = profile.includeInAll,
                            )
                        }
                    }
                    if (servers.isEmpty()) throw ConfigSyncException("没有可导出的服务器配置")
                    skipped = selected.size - servers.size
                    val json = Json { encodeDefaults = true }
                    json.encodeToString(
                        Payload.serializer(),
                        Payload(exported_at = Instant.now().toString(), servers = servers),
                    )
                }
                _ui.value = _ui.value.copy(
                    exportBusy = false,
                    exportText = text,
                    // The "skipped" notice is carried by onCopied(skipped) and
                    // rendered by the dialog; exportError stays reserved for
                    // real failures (and copy failure).
                    exportError = null,
                )
                onCopied(text, skipped)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ConfigSyncException) {
                _ui.value = _ui.value.copy(exportBusy = false, exportError = e.message ?: "导出失败")
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(exportBusy = false, exportError = "导出失败")
            }
        }
    }

    /** Decodes + validates the pasted text and builds the import preview.
     *  [password] is only needed for old encrypted envelopes; it is zeroed as
     *  soon as decoding finishes (or immediately on a busy early-return). */
    fun previewImport(text: String, password: CharArray? = null) {
        if (_ui.value.importBusy) {
            password?.fill('\u0000')
            return
        }
        _ui.value = _ui.value.copy(
            importBusy = true,
            importError = null,
            importResult = null,
            importNeedsPassword = false,
        )
        viewModelScope.launch {
            try {
                val decoded = withContext(Dispatchers.Default) {
                    val legacy = ConfigSyncCrypto.isLegacyEnvelope(text)
                    if (legacy && (password == null || password.isEmpty())) {
                        null to true
                    } else {
                        val raw = if (legacy) {
                            ConfigSyncCrypto.decrypt(password!!, text).decodeToString()
                        } else {
                            // Plaintext JSON exported by fengx.76+.
                            text.trim().removePrefix("\uFEFF").trim()
                        }
                        validatePayload(
                            Json { ignoreUnknownKeys = true }
                                .decodeFromString(Payload.serializer(), raw),
                        ) to legacy
                    }
                }
                val payload = decoded.first
                if (payload == null) {
                    _ui.value = _ui.value.copy(importBusy = false, importNeedsPassword = true)
                    return@launch
                }
                val locals = repository.profiles.first().associateBy { it.id }
                _ui.value = _ui.value.copy(
                    importBusy = false,
                    importNeedsPassword = false,
                    preview = payload.servers.map { s ->
                        val local = locals[s.server_id]
                        ImportCandidate(s, local != null, local?.name, useImported = true)
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: SerializationException) {
                _ui.value = _ui.value.copy(importBusy = false, importError = "导入失败：数据无效")
            } catch (e: ConfigSyncException) {
                val legacy = runCatching { ConfigSyncCrypto.isLegacyEnvelope(text) }.getOrDefault(false)
                _ui.value = _ui.value.copy(
                    importBusy = false,
                    importNeedsPassword = legacy,
                    importError = e.message ?: "导入失败",
                )
            } catch (e: IllegalArgumentException) {
                val legacy = runCatching { ConfigSyncCrypto.isLegacyEnvelope(text) }.getOrDefault(false)
                _ui.value = _ui.value.copy(
                    importBusy = false,
                    importNeedsPassword = legacy,
                    importError = "数据校验失败：${e.message ?: "字段缺失"}",
                )
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(importBusy = false, importError = "导入失败：数据无效")
            } finally {
                password?.fill('\u0000')
            }
        }
    }

    /** Schema + field validation BEFORE any local write (go.md §8.3). */
    private fun validatePayload(parsed: Payload): Payload {
        if (parsed.format != "codeg-mobile-config" || parsed.schema_version != 1) {
            throw ConfigSyncException("不支持的数据格式")
        }
        // R14: server_id lands in the Servers editor nav route (MainShell) and
        // as a profile id everywhere — a hand-crafted payload used to be able
        // to smuggle route metacharacters (%&?=/) or control chars through the
        // preview (which does not even display the id). Constrain to the
        // charset the app itself generates (UUID ⊂ this); name gets a length
        // bound so a 100KB string can't park itself in Compose Text.
        val idPattern = Regex("[A-Za-z0-9._-]{1,64}")
        parsed.servers.forEach { s ->
            require(s.server_id.isNotBlank() && s.base_url.isNotBlank() && s.token.isNotBlank()) { "缺少必要字段" }
            require(idPattern.matches(s.server_id)) { "server_id 含非法字符" }
            require(s.name.length <= 64) { "设备名过长" }
        }
        if (parsed.servers.size > 200) throw ConfigSyncException("设备数量超出限制")
        // R14: same door the manual editor uses — normalize (scheme default,
        // /api strip) and require http(s), so an imported host:8080 or file://
        // URL fails here with a clear message instead of an obscure scheme
        // error at request time. Also dedupe by server_id: duplicates made
        // toggleUse flip two rows together and applied-count double-report.
        return parsed.copy(servers = parsed.servers
            .map { s ->
                val url = app.codeg.android.core.network.CodegClient.normalizeBaseUrl(s.base_url)
                require(url.startsWith("http://") || url.startsWith("https://")) {
                    "base_url 必须是 http(s) 地址"
                }
                s.copy(base_url = url)
            }
            .distinctBy { it.server_id })
    }

    fun toggleUse(serverId: String) {
        val preview = _ui.value.preview ?: return
        _ui.value = _ui.value.copy(preview = preview.map {
            if (it.payload.server_id == serverId) it.copy(useImported = !it.useImported) else it
        })
    }

    /**
     * Applies the confirmed import. Validation already happened in
     * [previewImport]; writes are sequential and each is a full upsert, so a
     * failure aborts the rest and reports exactly what landed.
     */
    fun applyImport() {
        if (_ui.value.importBusy) return
        val preview = _ui.value.preview ?: return
        val chosen = preview.filter { it.useImported }
        if (chosen.isEmpty()) {
            _ui.value = _ui.value.copy(preview = null, importResult = "没有选择要导入的服务器")
            return
        }
        _ui.value = _ui.value.copy(importBusy = true, importError = null)
        viewModelScope.launch {
            var applied = 0
            var failure: String? = null
            for (c in chosen) {
                try {
                    repository.save(
                        app.codeg.android.core.datastore.ServerProfile(
                            id = c.payload.server_id,
                            name = c.payload.name,
                            baseUrl = c.payload.base_url, // R14: already normalized + scheme-checked at preview
                            visible = c.payload.visible,
                            includeInAll = c.payload.include_in_all,
                        ),
                        c.payload.token,
                    )
                    applied++
                } catch (e: Exception) {
                    failure = "前 $applied 台已写入，${c.payload.name} 写入失败，其余未导入；该服务器 Token 可能已部分覆盖，请重新编辑"
                    break
                }
            }
            // Warn when an imported entry replaced the currently selected device —
            // that device's URL/token silently changed.
            val selectedId = repository.selectedId.first()
            val overwroteSelected = failure == null && chosen.any { it.useImported && it.existsLocally && it.payload.server_id == selectedId }
            _ui.value = _ui.value.copy(
                importBusy = false,
                preview = null,
                importResult = (failure ?: "已导入 $applied 台服务器") +
                    (if (overwroteSelected) "（注意：当前选中设备的配置已被导入覆盖）" else ""),
            )
        }
    }

    fun copyFailed() {
        _ui.value = _ui.value.copy(exportError = "复制到剪贴板失败，请重试")
    }

    fun resetExport() {
        exportLoadSeq += 1
        _ui.value = _ui.value.copy(
            exportText = null,
            exportError = null,
            exportCandidates = null,
            exportSelected = emptySet(),
        )
    }

    fun resetImport() {
        _ui.value = _ui.value.copy(
            preview = null,
            importError = null,
            importResult = null,
            importNeedsPassword = false,
        )
    }
}
