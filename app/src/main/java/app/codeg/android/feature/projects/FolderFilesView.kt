package app.codeg.android.feature.projects

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Toc
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import app.codeg.android.core.designsystem.component.openWithWorkspaceFile
import app.codeg.android.core.designsystem.component.openWorkspaceHtmlInBrowser
import app.codeg.android.core.designsystem.component.isHtmlDocument
import app.codeg.android.core.designsystem.component.isOpenWithMediaType
import app.codeg.android.core.designsystem.component.lastPathSegment
import app.codeg.android.core.designsystem.component.unifiedPath
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.codeg.android.R
import app.codeg.android.core.designsystem.component.CodegTextField
import app.codeg.android.core.designsystem.component.CodegSegmented
import app.codeg.android.core.designsystem.component.DocShareButton
import app.codeg.android.core.designsystem.component.EmptyState
import app.codeg.android.core.designsystem.component.ImageViewerDialog
import app.codeg.android.core.designsystem.component.ImageViewerSource
import app.codeg.android.core.designsystem.component.InlineError
import app.codeg.android.core.designsystem.component.LoadingView
import app.codeg.android.core.designsystem.component.PrimaryButton
import app.codeg.android.core.designsystem.component.sheetContentScrollLock
import app.codeg.android.core.designsystem.markdown.OutlineAwareMarkdownBody
import app.codeg.android.core.designsystem.markdown.outlineEntries
import app.codeg.android.core.designsystem.markdown.parseMarkdownBlocks
import app.codeg.android.core.designsystem.theme.CodegTheme
import app.codeg.android.core.datastore.FILE_SORT_MODE_NAME
import app.codeg.android.core.datastore.FILE_SORT_MODE_SIZE
import app.codeg.android.core.datastore.FILE_SORT_MODE_TIME
import app.codeg.android.core.datastore.FILE_SORT_MODE_TYPE
import app.codeg.android.core.designsystem.component.MiddleEllipsisText
import app.codeg.android.core.model.DirectoryItem
import app.codeg.android.core.network.ApiError
import app.codeg.android.core.network.CodegClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Recursive file browser with an internal directory stack + file preview. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FolderFilesView(
    client: CodegClient,
    rootPath: String,
    startPath: String? = null,
    // 批v183-C: sort preference lives in AppSettings; this view is VM-less so
    // the hosting screen passes the current mode and a persistence callback.
    // 批v194: the direction flag joins (dirs-first never flips; see sortItems).
    fileSortMode: String = FILE_SORT_MODE_NAME,
    onSortChange: (String) -> Unit = {},
    fileSortDesc: Boolean = false,
    onSortDescChange: (Boolean) -> Unit = {},
) {
    val colors = CodegTheme.colors
    // 批v176: startPath lets a jump land BELOW/OUTSIDE the workspace root without
    // registering anything; writes still anchor to rootPath and fail cleanly outside.
    // Saveable: the climb-above position survives rotation like preview/edit do.
    var stack by rememberSaveable { mutableStateOf(listOf(startPath ?: rootPath)) }
    // Saveable: preview/edit survive rotation.
    var previewPath by rememberSaveable { mutableStateOf<String?>(null) }
    var editPath by rememberSaveable { mutableStateOf<String?>(null) }
    // 批v186: name filter — mirrors the tree's search field (same strings).
    var filterOpen by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("") }
    // Content recovered from a failed create-with-content; consumed once by the editor.
    var pastedRecovery by remember { mutableStateOf<String?>(null) }

    // 批v180-C: preview/edit live in FileSurfaceHost now (one implementation
    // shared with the 批v180 tree); back handling here only guards the stack —
    // while a file surface is open, the host's own handler (composed later) wins.
    androidx.activity.compose.BackHandler(enabled = editPath == null && previewPath == null && stack.size > 1) {
        stack = stack.dropLast(1)
    }

    val editing = editPath
    if (editing != null) {
        FileSurfaceHost(
            client, rootPath, editing,
            startInEditor = true,
            initialText = pastedRecovery,
            onDismiss = { editPath = null },
        )
        // One-shot seed: once consumed (or the user backs out without the editor taking
        // it), the paste must not reappear in a later unrelated edit.
        pastedRecovery = null
        return
    }

    val preview = previewPath
    if (preview != null) {
        FileSurfaceHost(
            client, rootPath, preview,
            onDismiss = { previewPath = null },
        )
        return
    }
    val dir = stack.last()
    var result by remember(dir) { mutableStateOf<Result<List<DirectoryItem>>?>(null) }
    var refreshTick by remember(dir) { mutableStateOf(0) }
    LaunchedEffect(dir, refreshTick) {
        result = try {
            Result.success(client.listDirectoryWithFiles(dir))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    val refresh: () -> Unit = { refreshTick++ }

    var actionTarget by remember { mutableStateOf<DirectoryItem?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var showNewSheet by remember { mutableStateOf(false) }
    var showUploadBrowser by remember { mutableStateOf(false) }
    var uploadTargetDir by remember { mutableStateOf<String?>(null) }
    var uploadBusy by remember { mutableStateOf(false) }
    var uploadMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val outsideWorkspaceMsg = stringResource(R.string.files_outside_workspace)
    val genericErrorMsg = stringResource(R.string.files_error)
    val tooLargeMsg = stringResource(R.string.files_too_large_edit)

    // SAF multi-pick. The target dir is chosen first (server browser, stored relative),
    // then files. Per-file failures are counted, not aborting the batch.
    val pickUpload = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val target = uploadTargetDir
        if (uris.isEmpty() || target == null) return@rememberLauncherForActivityResult
        scope.launch {
            uploadBusy = true
            actionError = null
            uploadMessage = context.getString(R.string.files_upload_started)
            var ok = 0
            var failed = 0
            try {
                for (uri in uris) {
                    try {
                        val resolver = context.contentResolver
                        val name = queryDisplayName(resolver, uri) ?: uri.lastPathSegment ?: continue
                        val size = querySize(resolver, uri) ?: 0L
                        withContext(Dispatchers.IO) {
                            client.uploadWorkspaceFile(rootPath, target, name, size) { resolver.openInputStream(uri)!! }
                        }
                        ok++
                    } catch (_: Exception) {
                        // Keep uploading the rest; the summary reports both counts.
                        failed++
                    }
                }
                uploadMessage = buildString {
                    append(context.getString(R.string.files_upload_done, ok))
                    if (failed > 0) append(" · ").append(context.getString(R.string.files_upload_failed_count, failed))
                }
                refresh()
            } finally {
                uploadBusy = false
            }
        }
    }

    val r = result
    // 批v194 M2 (D1=C): the server's list_directory_with_files carries no mtime,
    // so "sort by time" is fed app-side: small text files get a read probe whose
    // FileEditContent.mtimeMs fills DirectoryItem.mtimeMs. Caps keep it cheap —
    // ≤30 probeable files per dir, ≤512 KB each, binary extensions skipped,
    // ≤4 concurrent probes, path+size cache survives dir navigation. Probed-null
    // files (big/binary/outside-root failures) simply sink to the oldest end.
    val probeCache = remember { java.util.concurrent.ConcurrentHashMap<String, Long>() }
    var mtimeMap by remember(dir) { mutableStateOf<Map<String, Long>>(emptyMap()) }
    // R1-B: probe only feeds TIME sort — skip the RPCs entirely in other modes.
    // Manual refresh (refreshTick) clears the cache so a same-size in-place edit
    // gets re-probed instead of showing a stale mtime forever.
    LaunchedEffect(r, refreshTick, fileSortMode) {
        val list = r?.getOrNull() ?: return@LaunchedEffect
        if (fileSortMode != FILE_SORT_MODE_TIME) return@LaunchedEffect
        if (refreshTick > 0) probeCache.clear()
        val probeable = list.filter {
            // Unknown size must NOT be treated as tiny (R1-B): readFileForEdit
            // downloads the whole file just for its mtime.
            !it.isDir && it.size != null && it.size <= PROBE_MAX_BYTES &&
                it.name.substringAfterLast('.', "").lowercase() !in BINARY_EXTS
        }
        if (probeable.size > PROBE_MAX_FILES) {
            mtimeMap = emptyMap()
            return@LaunchedEffect
        }
        val dirMap = java.util.concurrent.ConcurrentHashMap<String, Long>()
        val sem = Semaphore(4)
        try {
            coroutineScope {
                for (f in probeable) {
                    val cached = probeCache["${f.path}:${f.size}"]
                    if (cached != null) {
                        dirMap[f.path] = cached
                        continue
                    }
                    // The permit must wrap the READ, not the launch — withPermit
                    // around launch releases as soon as the child STARTS.
                    launch {
                        sem.withPermit {
                            runCatching { client.readFileForEdit(rootPath, f.path).mtimeMs }.getOrNull()
                                ?.let { mt ->
                                    probeCache["${f.path}:${f.size}"] = mt
                                    dirMap[f.path] = mt
                                }
                        }
                    }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // Probe failures are cosmetic (no time shown); never break the listing.
        }
        mtimeMap = dirMap
    }
    when {
        r == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingView(message = stringResource(R.string.common_loading)) }
        r.isFailure -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            InlineError(Icons.AutoMirrored.Rounded.InsertDriveFile, stringResource(R.string.files_load_failed), r.exceptionOrNull()?.message ?: stringResource(R.string.files_error), onRetry = refresh)
        }
        else -> {
            // R1-B P1: the raw listing's mtimeMs is null (server carries none) —
            // TIME sort must consume the PROBED times, or every file ties on the
            // sentinel and "sort by time" silently degrades to server order.
            val items = sortItems(
                r.getOrDefault(emptyList()).map { it.copy(mtimeMs = mtimeMap[it.path] ?: it.mtimeMs) },
                fileSortMode,
                fileSortDesc,
            ).filter { filter.isBlank() || it.name.contains(filter, ignoreCase = true) }
            // fengx.82: Windows 服务器 dir 是 `\` 路径 — 归一后取名/判父/判界，
            // 否则子目录恒报「不在工作区」横幅、没有 `..` 行回不去上层。
            val dirNorm = unifiedPath(dir)
            val rootNorm = unifiedPath(rootPath)
            val dirName = dirNorm.substringAfterLast('/')
            // Parent of the current dir ("/" has none) — lets the stack climb ABOVE
            // the workspace root toward /mnt, mirroring DirectoryBrowserSheet's "..".
            val parentPath = when {
                dirNorm == "/" || !dirNorm.contains('/') -> ""
                dirNorm.substringBeforeLast('/').isEmpty() -> "/"
                else -> dirNorm.substringBeforeLast('/')
            }
            // Trailing-slash exact: a sibling like /mnt/Projects/foobar must not pass
            // a startsWith("/mnt/Projects/foo") probe (批v176 R2).
            val outsideRoot = rootNorm.isNotEmpty() &&
                !(dirNorm == rootNorm || dirNorm.startsWith("$rootNorm/"))
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        dirName,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = colors.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    // 批v186: filter toggle — accent while a query is active,
                    // matching the tree's search button behavior.
                    IconButton(onClick = { filterOpen = !filterOpen }) {
                        Icon(
                            Icons.Rounded.Search,
                            contentDescription = stringResource(R.string.files_tree_search),
                            tint = if (filter.isNotBlank()) colors.accent else colors.textSecondary,
                        )
                    }
                    FilesToolbarMenu(
                        onNewFile = { showNewSheet = true },
                        onUpload = { showUploadBrowser = true },
                        sortMode = fileSortMode,
                        onSortChange = onSortChange,
                        sortDesc = fileSortDesc,
                        onSortDescChange = onSortDescChange,
                    )
                }
                if (filterOpen) {
                    TextField(
                        value = filter,
                        onValueChange = { filter = it },
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.files_tree_search_hint), fontSize = 13.sp) },
                        textStyle = LocalTextStyle.current.copy(fontSize = 13.sp),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                    )
                }
                if (outsideRoot) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Rounded.Info, null, tint = colors.textTertiary, modifier = Modifier.size(12.dp))
                        Text(
                            stringResource(R.string.files_outside_workspace),
                            fontSize = 10.sp,
                            color = colors.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    // In-stack back first; at the stack base keep climbing via the
                    // computed parent (above the root once startPath/outside browsing).
                    if (stack.size > 1 || parentPath.isNotEmpty()) {
                        item("up") {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                                // 批v176 R2: pop only when the previous entry IS the
                                // current dir's parent (undoing a descent); once ABOVE
                                // the root the previous entry is a CHILD of the current
                                // dir, so popping here would navigate DOWN — keep
                                // appending the computed parent instead.
                                // fengx.82: stack 里是服务器原生 `\` 路径，parentPath
                                // 是归一 `/` 视图 — 比较前也归一，否则 Windows 上永远
                                // 不等，回退从 pop 变 append、stack 重复增长。
                                stack = if (stack.size > 1 && unifiedPath(stack[stack.size - 2]) == parentPath) {
                                    stack.dropLast(1)
                                } else {
                                    stack + parentPath
                                }
                            }.padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Rounded.ArrowUpward, null, tint = colors.textSecondary, modifier = Modifier.size(20.dp))
                                Text("..", fontFamily = FontFamily.Monospace, color = colors.textSecondary)
                            }
                        }
                    }
                    if (items.isEmpty()) {
                        item("empty") { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { EmptyState(Icons.Rounded.Folder, stringResource(R.string.files_empty_folder), stringResource(R.string.files_empty_folder_message)) } }
                    }
                    items(items, key = { it.path }) { item ->
                        FileRow(
                            item,
                            mtimeMs = mtimeMap[item.path] ?: item.mtimeMs,
                            onLongClick = { actionTarget = item },
                        ) {
                            if (item.isDir) stack = stack + item.path else previewPath = item.path
                        }
                    }
                }
            }
        }
    }

    actionTarget?.let { target ->
        FileActionSheet(
            client = client,
            rootPath = rootPath,
            target = target,
            outsideWorkspaceMsg = outsideWorkspaceMsg,
            onDismiss = { actionTarget = null },
            onOpen = {
                actionTarget = null
                if (target.isDir) stack = stack + target.path else previewPath = target.path
            },
            onEdit = {
                actionTarget = null
                previewPath = target.path
            },
            onDone = {
                actionTarget = null
                refresh()
            },
        )
    }

    if (showNewSheet) {
        NewEntrySheet(
            parentPath = dir,
            onCreate = { name, isDir, content ->
                showNewSheet = false
                // path param is the parent dir, workspace-relative ("" = root).
                runFileAction(scope, refresh, { actionError = it }) {
                    // 批v180-D: the flow moved into createEntryWithContent — shared
                    // with the 批v180 tree's create sheet. Recovery paths still land
                    // in the editor (paste seed / empty new file), errors in actionError.
                    createEntryWithContent(
                        client, rootPath, dir, name, isDir, content,
                        outsideWorkspaceMsg = outsideWorkspaceMsg,
                        tooLargeMsg = tooLargeMsg,
                        genericErrorMsg = genericErrorMsg,
                        onError = { actionError = it },
                        onRecoverInEditor = { absPath, seed ->
                            editPath = absPath
                            pastedRecovery = seed
                        },
                    )
                }
            },
            onDismiss = { showNewSheet = false },
        )
    }

    if (showUploadBrowser) {
        // Pick the destination directory with the server browser, then SAF-pick files.
        DirectoryBrowserSheet(
            title = stringResource(R.string.files_upload_title),
            confirmLabel = stringResource(R.string.files_upload_pick_target),
            loadHome = { client.getHomeDirectory() },
            loadDirs = { p -> client.listDirectoryEntries(p) },
            onSelect = { selected ->
                showUploadBrowser = false
                // Server expects a workspace-relative target ("" = root); the browser
                // hands out absolute paths, and an absolute one would be silently
                // re-rooted inside the workspace as junk directories.
                val relTarget = relPathOrNull(rootPath, selected)
                if (relTarget == null) {
                    actionError = outsideWorkspaceMsg
                } else {
                    uploadTargetDir = relTarget
                    pickUpload.launch(emptyArray())
                }
            },
            onDismiss = { showUploadBrowser = false },
        )
    }

    if (uploadBusy) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), color = colors.accent)
    }
    actionError?.let { err ->
        Text(
            err,
            fontSize = 11.sp,
            color = colors.danger,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        )
    }
    uploadMessage?.let { msg ->
        Text(
            msg,
            fontSize = 11.sp,
            color = colors.textSecondary,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        )
    }
}

/** Navigate back through the browser's three layers: editor → preview → directory stack. */
/** Toolbar overflow: new file/folder + upload + sort mode. Upload target chosen via server browser. */
@Composable
private fun FilesToolbarMenu(
    onNewFile: () -> Unit,
    onUpload: () -> Unit,
    sortMode: String,
    onSortChange: (String) -> Unit,
    sortDesc: Boolean = false,
    onSortDescChange: (Boolean) -> Unit = {},
) {
    val colors = CodegTheme.colors
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.files_manage), tint = colors.textSecondary)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.files_new_file)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.NoteAdd, null, modifier = Modifier.size(18.dp)) },
                onClick = { expanded = false; onNewFile() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.files_upload)) },
                leadingIcon = { Icon(Icons.Rounded.UploadFile, null, modifier = Modifier.size(18.dp)) },
                onClick = { expanded = false; onUpload() },
            )
            // 批v183-C: sort mode as radio pair — kept in the overflow so the
            // toolbar row itself stays uncluttered (the "界面乱" constraint).
            // 批v194: the pair grows to four keys + a direction toggle; dirs stay
            // first under every key, the flip only reverses the files.
            SortMenuItem(stringResource(R.string.files_sort_name), sortMode == FILE_SORT_MODE_NAME) {
                expanded = false; onSortChange(FILE_SORT_MODE_NAME)
            }
            SortMenuItem(stringResource(R.string.files_sort_size), sortMode == FILE_SORT_MODE_SIZE) {
                expanded = false; onSortChange(FILE_SORT_MODE_SIZE)
            }
            SortMenuItem(stringResource(R.string.files_sort_time), sortMode == FILE_SORT_MODE_TIME) {
                expanded = false; onSortChange(FILE_SORT_MODE_TIME)
            }
            SortMenuItem(stringResource(R.string.files_sort_type), sortMode == FILE_SORT_MODE_TYPE) {
                expanded = false; onSortChange(FILE_SORT_MODE_TYPE)
            }
            SortMenuItem(stringResource(R.string.files_sort_desc), sortDesc) {
                expanded = false; onSortDescChange(!sortDesc)
            }
        }
    }
}

/** Radio-style overflow row: check marks the active sort key / direction. */
@Composable
private fun SortMenuItem(label: String, checked: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        trailingIcon = if (checked) {
            { Icon(Icons.Rounded.Check, null, tint = CodegTheme.colors.accent, modifier = Modifier.size(18.dp)) }
        } else null,
        onClick = onClick,
    )
}

/** SAF display-name lookup for a picked document. */
private fun queryDisplayName(resolver: android.content.ContentResolver, uri: android.net.Uri): String? =
    runCatching {
        resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx) else null
            } else null
        }
    }.getOrNull()

private fun querySize(resolver: android.content.ContentResolver, uri: android.net.Uri): Long? =
    runCatching {
        resolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                if (idx >= 0 && !c.isNull(idx)) c.getLong(idx) else null
            } else null
        }
    }.getOrNull()

/** 批v201 (R16 🟠1): the media preview's auto-open effect re-runs on rotation /
 *  process recreation — a full re-download of a (possibly hundreds-of-MB) file
 *  plus a second chooser stacked on the first. The guard is process-level so it
 *  survives the composition swap; entries drop in a finally so a failed or
 *  cancelled open can be retried, and the download runs on an app-level scope so
 *  it finishes (and opens its chooser) instead of dying with the old composition. */
private val mediaOpenInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
private val mediaOpenScope = kotlinx.coroutines.CoroutineScope(
    kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate,
)

/** Run [block] on IO, then refresh; failures surface via [onError] instead of being swallowed. */
private fun runFileAction(
    scope: kotlinx.coroutines.CoroutineScope,
    refresh: () -> Unit,
    onError: (String) -> Unit,
    block: suspend () -> Unit,
) {
    scope.launch {
        try {
            withContext(Dispatchers.IO) { block() }
            refresh()
        } catch (e: Exception) {
            onError(e.message ?: e.javaClass.simpleName)
        }
    }
}

/** Per-file/folder actions, opened by long-press on a row. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FileActionSheet(
    client: CodegClient,
    rootPath: String,
    target: DirectoryItem,
    outsideWorkspaceMsg: String,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDone: () -> Unit,
) {
    val colors = CodegTheme.colors
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showMove by remember { mutableStateOf(false) }
    var showDownloadBrowser by remember { mutableStateOf(false) }
    var shareBusy by remember { mutableStateOf(false) }
    // 批v129: copy-absolute-path feedback (brief confirmation text under the path).
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1500); copied = false } }
    val context = androidx.compose.ui.platform.LocalContext.current
    // 审查F4: the display root can sit ABOVE the write anchor (breadcrumb
    // re-root / tree long-press). Reads (display/open-with/download) keep the
    // 批v178 re-root semantics and work anywhere — the old removePrefix left an
    // absolute path here for out-of-root targets, and the server answered the
    // open-with/download rows with "Path must be relative" (2026-12-03 user
    // report: a Word doc under /mnt/Projects/卖房中介案 dead-ended all rows).
    // WRITES need a real in-anchor relative path — the three write rows refuse
    // with the explicit error when the target sits outside ("" is an
    // unreachable placeholder: the dialogs only open from the guarded rows).
    val relForReadPair = relPathOrNull(rootPath, target.path)?.let { rootPath to it }
        ?: outsideRootRead(rootPath, target.path)
    val relForWrite = relPathOrNull(rootPath, target.path) ?: ""

    fun run(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            error = null
            try {
                withContext(Dispatchers.IO) { block() }
                onDone()
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                busy = false
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Text(target.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(relForReadPair?.second ?: target.path, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = colors.textTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            if (copied) {
                Text(stringResource(R.string.folders_path_copied), color = colors.accent, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            }
            error?.let {
                Text(it, color = colors.danger, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }
            ActionRow(Icons.Rounded.Visibility, stringResource(R.string.files_action_open)) { onOpen() }
            if (!target.isDir) {
                // 编辑 only for shapes the text editor can read — binary files get a
                // server rejection, not an editor.
                val editableKind = previewKindOf(target.name).let { it == PreviewKind.TEXT || it == PreviewKind.MARKDOWN }
                if (editableKind) {
                    ActionRow(Icons.Rounded.Edit, stringResource(R.string.files_action_edit)) { onEdit() }
                }
                ActionRow(Icons.Rounded.Download, stringResource(R.string.files_action_download)) {
                    if (relForReadPair == null) error = outsideWorkspaceMsg else showDownloadBrowser = true
                }
                // 批v125: pull the file into the app cache, then hand the URI to the
                // system — the Android open-with card decides which app handles it.
                ActionRow(Icons.AutoMirrored.Rounded.OpenInNew, stringResource(R.string.files_action_open_with)) {
                    if (shareBusy) return@ActionRow
                    val pair = relForReadPair
                    if (pair == null) {
                        error = outsideWorkspaceMsg
                    } else {
                        shareBusy = true
                        error = null
                        scope.launch {
                            val result = runCatching {
                                openWithWorkspaceFile(context, client, pair.first, pair.second, target.name)
                            }
                            shareBusy = false
                            result.fold(
                                onSuccess = {
                                    error = null
                                },
                                onFailure = { failure -> error = failure.message ?: failure.javaClass.simpleName },
                            )
                        }
                    }
                }
                // fengx.81: html 文件的「用浏览器打开」直连 — 回环 http 托管报告
                // 及其相对资源后弹浏览器选择器（Via/Edge/系统浏览器都在卡里）。
                if (isHtmlDocument(target.name)) {
                    ActionRow(Icons.Rounded.Public, stringResource(R.string.doc_preview_html_browser)) {
                        if (shareBusy) return@ActionRow
                        val pair = relForReadPair
                        if (pair == null) {
                            error = outsideWorkspaceMsg
                        } else {
                            shareBusy = true
                            error = null
                            scope.launch {
                                val launched = runCatching {
                                    openWorkspaceHtmlInBrowser(context, client, pair.first, pair.second, target.name)
                                }.getOrDefault(false)
                                shareBusy = false
                                if (!launched) {
                                    error = context.getString(R.string.doc_preview_open_failed)
                                }
                            }
                        }
                    }
                }
            }
            // 批v129: the absolute path is the most common thing to hand the agent
            // as context — copy it straight from the action sheet.
            ActionRow(Icons.Rounded.ContentCopy, stringResource(R.string.folders_action_copy_path)) {
                clipboard.setText(AnnotatedString(target.path))
                copied = true
            }
            ActionRow(Icons.Rounded.DriveFileRenameOutline, stringResource(R.string.files_action_rename)) {
                if (relForWrite.isEmpty()) error = outsideWorkspaceMsg else showRename = true
            }
            ActionRow(Icons.Rounded.UploadFile, stringResource(R.string.files_action_move)) {
                if (relForWrite.isEmpty()) error = outsideWorkspaceMsg else showMove = true
            }
            ActionRow(Icons.Rounded.Delete, stringResource(R.string.files_action_delete), tint = colors.danger) {
                if (relForWrite.isEmpty()) error = outsideWorkspaceMsg else confirmDelete = true
            }

            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp), color = colors.accent)
            }
        }
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.files_delete_title, target.name),
            message = if (target.isDir) stringResource(R.string.files_delete_dir_message) else stringResource(R.string.files_delete_file_message),
            confirmLabel = stringResource(R.string.files_action_delete),
            onConfirm = {
                confirmDelete = false
                run { client.deleteFileTreeEntry(rootPath, relForWrite) }
            },
            onDismiss = { confirmDelete = false },
        )
    }

    if (showRename) {
        TextInputDialog(
            title = stringResource(R.string.files_rename_title, target.name),
            initial = target.name,
            confirmLabel = stringResource(R.string.files_action_rename),
            onConfirm = { newName ->
                showRename = false
                run { client.renameFileTreeEntry(rootPath, relForWrite, newName) }
            },
            onDismiss = { showRename = false },
        )
    }

    if (showMove) {
        DirectoryBrowserSheet(
            title = stringResource(R.string.files_move_title, target.name),
            confirmLabel = stringResource(R.string.files_action_move),
            loadHome = { client.getHomeDirectory() },
            loadDirs = { p -> client.listDirectoryEntries(p) },
            onSelect = { destDir ->
                showMove = false
                val relDest = relPathOrNull(rootPath, destDir)
                if (relDest == null) {
                    error = outsideWorkspaceMsg
                } else {
                    run { client.moveFileTreeEntry(rootPath, relForWrite, relDest) }
                }
            },
            onDismiss = { showMove = false },
        )
    }

    if (showDownloadBrowser) {
        // Reads re-root outside the workspace (批v178 semantics); the row above
        // refuses when no sane (root, relative) pair exists.
        val readPair = requireNotNull(relForReadPair)
        DownloadTargetBrowser(
            client = client,
            rootPath = readPair.first,
            rel = readPair.second,
            onDone = { showDownloadBrowser = false; onDone() },
            onDismiss = { showDownloadBrowser = false },
        )
    }
}

/** SAF "create document" then stream the server file into it chunk-by-chunk. */
@Composable
private fun DownloadTargetBrowser(
    client: CodegClient,
    rootPath: String,
    rel: String,
    onDone: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                error = null
                try {
                    val out = context.contentResolver.openOutputStream(uri) ?: throw ApiError.Transport("Cannot open download target")
                    withContext(Dispatchers.IO) {
                        out.use { stream ->
                            client.downloadWorkspace(rootPath, rel, isDir = false) { chunk -> stream.write(chunk) }
                        }
                    }
                    onDone()
                } catch (e: Exception) {
                    error = e.message ?: e.javaClass.simpleName
                } finally {
                    busy = false
                }
            }
        } else {
            onDismiss()
        }
    }
    LaunchedEffect(Unit) { launcher.launch(rel.substringAfterLast('/')) }

    if (busy || error != null) {
        AlertDialog(error, busy, onDismiss)
    }
}

@Composable
private fun AlertDialog(error: String?, busy: Boolean, onDismiss: () -> Unit) {
    val colors = CodegTheme.colors
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(if (busy) R.string.files_downloading else R.string.files_download_failed)) },
        text = { Text(error ?: stringResource(R.string.files_download_in_progress)) },
        confirmButton = {
            if (!busy) TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_ok)) }
        },
    )
}

@Composable
private fun ActionRow(icon: ImageVector, label: String, tint: Color = CodegTheme.colors.textPrimary, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Text(label, fontSize = 14.sp, color = tint)
    }
}

/** New file / new folder prompt. For files, an optional content box (hidden while the
 *  folder kind is selected — the typed text is kept, not cleared, on kind switch). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewEntrySheet(parentPath: String, onCreate: (String, Boolean, String) -> Unit, onDismiss: () -> Unit) {
    val colors = CodegTheme.colors
    var name by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var isDir by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        // 批v179: scroll lock + verticalScroll — the content field grows
        // unbounded now (no maxLines cap; the cap was the double-scroll that
        // snapped the cursor to the top AND left long text unreachable), so the
        // outer column must be the only scroll container.
        Column(
            Modifier
                .fillMaxWidth()
                .sheetContentScrollLock()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Text(
                stringResource(R.string.files_new_title, parentPath.substringAfterLast('/')),
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            CodegSegmented(
                options = listOf(stringResource(R.string.files_new_file), stringResource(R.string.files_new_folder)),
                selectedIndex = if (isDir) 1 else 0,
                onSelect = { isDir = it == 1 },
                modifier = Modifier.padding(top = 12.dp),
            )
            CodegTextField(
                value = name,
                onValueChange = { name = it },
                label = stringResource(R.string.files_new_name),
                mono = true,
                modifier = Modifier.padding(top = 12.dp),
            )
            androidx.compose.animation.AnimatedVisibility(visible = !isDir) {
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text(stringResource(R.string.files_new_content_label)) },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, color = colors.textPrimary),
                    minLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                )
            }
            PrimaryButton(
                text = stringResource(R.string.common_create),
                onClick = { onCreate(name, isDir, content) },
                enabled = name.isNotBlank() && !name.contains('/') && name != "." && name != "..",
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
}

/** Destructive confirm with an explicit message. */
@Composable
private fun ConfirmDialog(title: String, message: String, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val colors = CodegTheme.colors
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message, color = colors.textSecondary) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel, color = colors.danger) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** Single-line text prompt (rename, etc.). */
@Composable
private fun TextInputDialog(title: String, initial: String, confirmLabel: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    val colors = CodegTheme.colors
    var value by remember { mutableStateOf(initial) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            CodegTextField(value = value, onValueChange = { value = it }, label = stringResource(R.string.files_new_name), mono = true)
        },
        confirmButton = {
            TextButton(onClick = { if (value.isNotBlank()) onConfirm(value.trim()) }) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(item: DirectoryItem, mtimeMs: Long?, onLongClick: () -> Unit, onClick: () -> Unit) {
    val colors = CodegTheme.colors
    val sizeLabel = item.size?.takeIf { !item.isDir }?.let { formatBytes(it) }
    // 批v194 M2: the second line carries "type · size · time" — the 批v183 single
    // line hid the extension on long names and gave no way to spot the file the
    // agent just wrote. Type doubles as the extension reveal for long names.
    val meta = buildList {
        add(
            when {
                item.isDir -> stringResource(R.string.files_type_dir)
                else -> item.name.substringAfterLast('.', "").uppercase().ifEmpty { stringResource(R.string.files_type_file) }
            },
        )
        sizeLabel?.let { add(it) }
        mtimeMs?.let { add(formatMtime(it)) }
    }.joinToString(" · ")
    ListItem(
        headlineContent = {
            MiddleEllipsisText(item.name, style = LocalTextStyle.current.copy(fontSize = 14.sp))
        },
        supportingContent = {
            Text(meta, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.textTertiary)
        },
        leadingContent = {
            Icon(
                if (item.isDir) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile,
                contentDescription = null,
                tint = if (item.isDir) colors.accent else colors.textSecondary,
                modifier = Modifier.size(20.dp),
            )
        },
        trailingContent = null,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent, headlineColor = colors.textPrimary),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    )
}

/** "MM-dd HH:mm" within the current year, else "yyyy-MM-dd" — the file-browser meta line. */
private fun formatMtime(ms: Long): String {
    val zoned = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
    val pattern = if (zoned.year == java.time.LocalDate.now().year) "MM-dd HH:mm" else "yyyy-MM-dd"
    return java.time.format.DateTimeFormatter.ofPattern(pattern, java.util.Locale.US).format(zoned)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
/**
 * Full-screen file preview (批v176): everything renders in ONE edge-to-edge
 * Dialog — the old inline pane + fullscreen toggle kept the project chrome
 * (the user's "top third is wasted" complaint) and could mount two render
 * trees. Header: close · path · edit · render/source · copy.
 */
private fun FilePreview(
    client: CodegClient,
    rootPath: String,
    absPath: String,
    onEdit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = CodegTheme.colors
    // 批v176 R2: outside-root paths no longer fall back to a bare filename (the old
    // substringAfterLast could resolve a same-named file INSIDE the workspace).
    // 批v178: outside-root files now READ via a re-rooted call (root = the file's
    // parent dir) — the server accepts any existing caller-supplied root, so
    // browsing outside the workspace previews instead of dead-ending.
    val rel = relPathOrNull(rootPath, absPath)
    val rootedPair = rel?.let { rootPath to it } ?: outsideRootRead(rootPath, absPath)
    val isMediaFile = remember(absPath) { isOpenWithMediaType(lastPathSegment(absPath)) }
    val previewContext = androidx.compose.ui.platform.LocalContext.current
    val outsideMsg = stringResource(R.string.files_outside_workspace)
    var result by remember(absPath) { mutableStateOf<Result<String>?>(null) }
    var loadTick by remember(absPath) { mutableStateOf(0) }
    var shareMode by rememberSaveable(absPath) { mutableStateOf<String?>(null) }
    val reload: () -> Unit = { loadTick++ }
    LaunchedEffect(absPath, loadTick) {
        if (isMediaFile) return@LaunchedEffect
        result = try {
            if (rootedPair == null) Result.failure(IllegalStateException(outsideMsg))
            else Result.success(client.readFilePreview(rootedPair.first, rootedPair.second).content)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    // Rendered vs raw: Markdown files default to rendered; everything else is raw-only.
    val kind = remember(absPath) { previewKindOf(absPath) }
    val scope = rememberCoroutineScope()
    var openWithError by remember(absPath) { mutableStateOf<String?>(null) }
    LaunchedEffect(absPath, isMediaFile) {
        if (!isMediaFile) return@LaunchedEffect
        openWithError = null
        val pair = rootedPair
        if (pair == null) {
            openWithError = outsideMsg
            return@LaunchedEffect
        }
        val key = "${pair.first}:${pair.second}"
        if (!mediaOpenInFlight.add(key)) return@LaunchedEffect
        mediaOpenScope.launch {
            try {
                openWithError = runCatching {
                    openWithWorkspaceFile(
                        context = previewContext,
                        client = client,
                        rootPath = pair.first,
                        path = pair.second,
                        fileName = lastPathSegment(absPath),
                    )
                    null
                }.getOrElse { it.message ?: previewContext.getString(app.codeg.android.R.string.files_read_failed) }
            } finally {
                mediaOpenInFlight.remove(key)
            }
        }
    }
    var rendered by remember(absPath, kind) { mutableStateOf(kind == PreviewKind.MARKDOWN) }
    var moreOpen by remember(absPath) { mutableStateOf(false) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val copiedMsg = stringResource(R.string.files_action_copied)
    // 批v195 拍板 3A: the file browser's rendered-markdown outline — same shared
    // body/card as the doc preview. Gated on actual headings so a heading-less
    // file shows no dead button.
    var outlineOpen by remember(absPath) { mutableStateOf(false) }
    val mdEntries = remember(result) {
        result?.getOrNull()?.let { outlineEntries(parseMarkdownBlocks(it)) }.orEmpty()
    }
    val previewContent = result?.getOrNull()

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(colors.bg)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Row(
                Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.common_close), tint = colors.textSecondary)
                }
                Text(
                    rel ?: absPath,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                // One tap swaps rendered/source; every secondary action lives in
                // the overflow so the title keeps real width on a phone.
                if (kind == PreviewKind.MARKDOWN) {
                    IconButton(onClick = { rendered = !rendered }, modifier = Modifier.size(40.dp)) {
                        Icon(
                            if (rendered) Icons.Rounded.Code else Icons.Rounded.Visibility,
                            contentDescription = stringResource(
                                if (rendered) R.string.files_preview_source else R.string.files_preview_rendered,
                            ),
                            tint = colors.textSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                if (
                    previewContent != null && previewContent.isNotEmpty() &&
                    (kind == PreviewKind.TEXT || kind == PreviewKind.MARKDOWN || kind == PreviewKind.HTML)
                ) {
                    DocShareButton(
                        fileName = lastPathSegment(absPath).ifEmpty { "document.txt" },
                        content = previewContent,
                        savedMode = shareMode,
                        onModePicked = { shareMode = it },
                    )
                }
                Box {
                    IconButton(onClick = { moreOpen = true }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.files_manage), tint = colors.textSecondary)
                    }
                    DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                        if (kind == PreviewKind.TEXT || kind == PreviewKind.MARKDOWN) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.files_action_edit)) },
                                leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    moreOpen = false
                                    onEdit()
                                },
                            )
                        }
                        if (kind == PreviewKind.MARKDOWN && rendered && mdEntries.isNotEmpty()) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.doc_preview_outline)) },
                                leadingIcon = { Icon(Icons.Rounded.Toc, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    moreOpen = false
                                    outlineOpen = !outlineOpen
                                },
                            )
                        }
                        if (previewContent != null && previewContent.isNotEmpty()) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.files_action_copy)) },
                                leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    moreOpen = false
                                    clipboard.setText(AnnotatedString(previewContent))
                                    android.widget.Toast.makeText(previewContext, copiedMsg, android.widget.Toast.LENGTH_SHORT).show()
                                },
                            )
                        }
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val r = result
                when {
                    r == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingView(stringResource(R.string.common_loading)) }
                    r.isFailure -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            InlineError(Icons.AutoMirrored.Rounded.InsertDriveFile, stringResource(R.string.files_read_failed), r.exceptionOrNull()?.message ?: stringResource(R.string.files_error), onRetry = reload)
                            // 批v202: binary files (Word/Excel/PDF/zip…) always fail the
                            // text preview RPC — offer the open-with escape hatch the
                            // session-detail preview has, instead of a dead Retry.
                            val readPair = rootedPair
                            if (readPair != null) {
                                TextButton(onClick = {
                                    scope.launch {
                                        runCatching {
                                            openWithWorkspaceFile(
                                                context = previewContext,
                                                client = client,
                                                rootPath = readPair.first,
                                                path = readPair.second,
                                                fileName = lastPathSegment(absPath),
                                            )
                                        }
                                    }
                                }, modifier = Modifier.padding(top = 8.dp)) {
                                    Text(stringResource(R.string.files_action_open_with))
                                }
                            }
                            // The absolute path is the first diagnostic anyone asks for.
                            Text(
                                absPath,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = colors.textTertiary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 24.dp),
                            )
                        }
                    }
                    else -> {
                        val content = r.getOrDefault("")
                        when {
                            content.isEmpty() -> EmptyFileState(absPath, onRetry = reload, onEdit = onEdit)
                            rendered && kind == PreviewKind.MARKDOWN -> MarkdownScrollContent(
                                content = content,
                                outlineOpen = outlineOpen,
                                onDismissOutline = { outlineOpen = false },
                            )
                            // rootedPair is non-null on this branch (a null pair always
                            // produced the failure above); the guard satisfies the compiler.
                            kind == PreviewKind.IMAGE && rootedPair != null -> ImagePreview(client, rootedPair.first, rootedPair.second)
                            kind == PreviewKind.HTML -> HtmlPreview(lastPathSegment(absPath), content)
                            else -> FileContent(content)
                        }
                    }
                }
                if (isMediaFile) {
                    openWithError?.let {
                        InlineError(Icons.AutoMirrored.Rounded.OpenInNew, stringResource(app.codeg.android.R.string.files_read_failed), it, onRetry = reload)
                    }
                }
            }
        }
    }
}

/**
 * The old empty state hid every header action behind `content.isNotEmpty()`,
 * so an empty file (or one the server silently returned empty for — the txt
 * report) looked like a dead tap. Show the path + retry + edit.
 */
@Composable
private fun EmptyFileState(absPath: String, onRetry: () -> Unit, onEdit: () -> Unit) {
    val colors = CodegTheme.colors
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        EmptyState(Icons.AutoMirrored.Rounded.InsertDriveFile, stringResource(R.string.files_empty_file), stringResource(R.string.files_empty_file_message))
        Text(
            absPath,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = colors.textTertiary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(onClick = onRetry) { Text(stringResource(R.string.common_retry)) }
            TextButton(onClick = onEdit) { Text(stringResource(R.string.files_action_edit)) }
        }
    }
}

private enum class PreviewKind { TEXT, MARKDOWN, IMAGE, HTML, OTHER }

/** Map a file name to how the preview should try to show it. */
private fun previewKindOf(name: String): PreviewKind {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "md", "markdown" -> PreviewKind.MARKDOWN
        "html", "htm" -> PreviewKind.HTML
        "png", "jpg", "jpeg", "gif", "webp", "bmp" -> PreviewKind.IMAGE
        "json", "xml", "yml", "yaml", "toml", "ini", "conf", "sh", "bash", "py", "rs", "kt", "java", "js", "ts", "tsx", "jsx", "css", "c", "h", "cpp", "go", "rb", "php", "sql", "txt", "log", "env", "gitignore", "lock", "gradle", "kts", "properties", "csv" -> PreviewKind.TEXT
        // No extension is common (Makefile, Dockerfile, LICENSE); give text a try.
        "" -> PreviewKind.TEXT
        else -> PreviewKind.OTHER
    }
}

/**
 * Rendered Markdown via the shared outline-aware body (批v195 拍板 3A): the
 * same block-anchored scroll + MindFS-dims TOC card as the doc preview. The
 * file preview is a plain Column (not the session timeline's LazyColumn), so
 * the block list scrolls as one unit.
 */
@Composable
private fun MarkdownScrollContent(content: String, outlineOpen: Boolean, onDismissOutline: () -> Unit) {
    OutlineAwareMarkdownBody(
        content = content,
        outlineOpen = outlineOpen,
        onDismissOutline = onDismissOutline,
        horizontalPadding = 12.dp,
        headerOffset = 8.dp,
    )
}

/** Image preview via `read_workspace_file_base64`, decoded on IO. Tap opens the
 *  pinch-zoom viewer (批v176: ImageViewerDialog existed but was never wired here). */
@Composable
private fun ImagePreview(client: CodegClient, rootPath: String, rel: String) {
    val colors = CodegTheme.colors
    var bitmap by remember(rel) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var base64 by remember(rel) { mutableStateOf<String?>(null) }
    var viewerOpen by remember(rel) { mutableStateOf(false) }
    var error by remember(rel) { mutableStateOf<String?>(null) }
    var loadTick by remember(rel) { mutableStateOf(0) }
    LaunchedEffect(rel, loadTick) {
        bitmap = null
        base64 = null
        error = null
        withContext(Dispatchers.IO) {
            try {
                val b64 = client.readWorkspaceFileBase64(rootPath, rel, maxBytes = 10 * 1024 * 1024)
                val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: throw ApiError.Decoding("Unsupported image format")
                base64 = b64
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Failed to load image"
            }
        }
    }
    val bmp = bitmap
    when {
        bmp != null -> Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = rel,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { viewerOpen = true },
            )
            if (viewerOpen) {
                base64?.let { b64 ->
                    ImageViewerDialog(
                        images = listOf(app.codeg.android.core.designsystem.component.ImageViewerSource.Base64(b64)),
                        onDismiss = { viewerOpen = false },
                    )
                }
            }
        }
        error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            InlineError(Icons.Rounded.Image, stringResource(R.string.files_read_failed), error!!, onRetry = { loadTick++ })
        }
        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingView(stringResource(R.string.common_loading)) }
    }
}

/**
 * Local HTML preview in a locked-down WebView: JS off, no file/content access,
 * network loads blocked (remote <img>/beacons too). The raw HTML string is loaded
 * via `loadDataWithBaseURL` so nothing touches the local filesystem.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun HtmlPreview(name: String, html: String) {
    val colors = CodegTheme.colors
    var showSource by remember(name) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            CodegSegmented(
                options = listOf(stringResource(R.string.files_preview_rendered), stringResource(R.string.files_preview_source)),
                selectedIndex = if (showSource) 1 else 0,
                onSelect = { showSource = it == 1 },
                modifier = Modifier.weight(1f),
            )
        }
        if (showSource) {
            FileContent(html)
        } else {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    android.webkit.WebView(ctx).apply {
                        // Hardened defaults: the preview is for reading, not executing
                        // or phoning home.
                        settings.javaScriptEnabled = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.blockNetworkLoads = true
                        settings.mediaPlaybackRequiresUserGesture = true
                        webViewClient = object : android.webkit.WebViewClient() {
                            // Block navigation away from the inlined document.
                            override fun shouldOverrideUrlLoading(view: android.webkit.WebView, request: android.webkit.WebResourceRequest): Boolean = true
                        }
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                    }
                },
                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
            )
        }
    }
}

@Composable
private fun FileContent(content: String) {
    val colors = CodegTheme.colors
    val truncationNote = stringResource(R.string.files_truncated_note, 4000)
    val lines = remember(content, truncationNote) {
        val all = content.split("\n")
        if (all.size > 4000) all.take(4000) + truncationNote else all
    }
    val gutterWidth = (lines.size.toString().length * 8 + 12).dp
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 12.dp).clip(RoundedCornerShape(10.dp)).background(colors.codeSurface).border(0.5.dp, colors.hairline, RoundedCornerShape(10.dp)),
    ) {
        items(lines.size) { i ->
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                Text("${i + 1}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = colors.textTertiary, modifier = Modifier.width(gutterWidth).padding(start = 6.dp, end = 6.dp))
                Text(lines[i].ifEmpty { " " }, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = colors.textSecondary)
            }
        }
    }
}

/**
 * Full-screen text editor: reads with an etag, saves with an optimistic lock, and
 * offers "overwrite anyway" when the file changed on disk since it was opened.
 * [onClose] is the clean exit; [onDirtyClose] runs instead when there are unsaved
 * edits, so the caller can show a discard confirmation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileEditorScreen(
    client: CodegClient,
    rootPath: String,
    absPath: String,
    onDirtyChange: (Boolean) -> Unit,
    onClose: () -> Unit,
    onDirtyClose: () -> Unit,
    initialText: String? = null,
) {
    val colors = CodegTheme.colors
    val scope = rememberCoroutineScope()
    // 批v176 R2: outside-root paths no longer fall back to a bare filename — the old
    // substringAfterLast could resolve a same-named file INSIDE the workspace, and a
    // save would overwrite it. 批v178: an outside-root file re-roots at its own
    // parent dir; read and save share the pair, so an explicit edit session still
    // writes back to the very same file. Un-rootable paths keep the explicit error.
    val rel = relPathOrNull(rootPath, absPath)
    val rootedPair = rel?.let { rootPath to it } ?: outsideRootRead(rootPath, absPath)
    val outsideMsg = stringResource(R.string.files_outside_workspace)
    val tooLargeMsg = stringResource(R.string.files_too_large_edit)

    var loading by remember { mutableStateOf(true) }
    var readOnly by remember { mutableStateOf(false) }
    var etag by remember { mutableStateOf<String?>(null) }
    var dirty by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var conflict by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var savedFlash by remember { mutableStateOf(false) }

    fun load() {
        scope.launch {
            loading = true
            error = null
            val rooted = rootedPair
            if (rooted == null) {
                error = outsideMsg
                loading = false
                return@launch
            }
            try {
                val edit = withContext(Dispatchers.IO) { client.readFileForEdit(rooted.first, rooted.second) }
                if (edit.content.length > MAX_EDIT_CHARS) {
                    error = tooLargeMsg
                } else {
                    text = edit.content
                    etag = edit.etag
                    readOnly = edit.readOnly
                    dirty = false
                    onDirtyChange(false)
                    conflict = false
                    // A failed create-with-content handed us the pasted text: seed the
                    // editor with it (marking dirty so a save is one tap away) instead of
                    // showing the server's empty file and losing the paste.
                    if (!initialText.isNullOrEmpty() && text.isEmpty() && !readOnly) {
                        text = initialText.take(MAX_EDIT_CHARS)
                        dirty = true
                        onDirtyChange(true)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                loading = false
            }
        }
    }
    LaunchedEffect(absPath) { load() }

    fun save(force: Boolean) {
        val currentEtag = etag ?: return
        // Same outside-root guard as load(): an un-rootable path must never
        // reach the save path (it could resolve a same-named file inside the
        // workspace); a re-rooted pair writes back at its own root.
        val rooted = rootedPair ?: return
        scope.launch {
            saving = true
            error = null
            try {
                val result = withContext(Dispatchers.IO) {
                    client.saveFileContent(rooted.first, rooted.second, text, if (force) null else currentEtag)
                }
                etag = result.etag
                dirty = false
                onDirtyChange(false)
                conflict = false
                savedFlash = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (client.isEtagConflict(e)) {
                    conflict = true
                } else {
                    error = e.message ?: e.javaClass.simpleName
                }
            } finally {
                saving = false
            }
        }
    }

    Column(Modifier.fillMaxSize().background(colors.bg).imePadding()) {
        TopAppBar(
            title = { Text(rel ?: absPath, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, fontFamily = FontFamily.Monospace) },
            navigationIcon = {
                IconButton(onClick = { if (dirty) onDirtyClose() else onClose() }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = colors.textPrimary)
                }
            },
            actions = {
                if (savedFlash) {
                    Text(stringResource(R.string.files_saved), fontSize = 12.sp, color = colors.accent, modifier = Modifier.padding(end = 8.dp))
                }
                IconButton(
                    onClick = { save(force = false) },
                    enabled = !loading && !readOnly && dirty && !saving && etag != null,
                ) {
                    Icon(Icons.Rounded.Save, contentDescription = stringResource(R.string.files_save), tint = if (dirty && !readOnly) colors.accent else colors.textTertiary)
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, titleContentColor = colors.textPrimary),
        )
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingView(stringResource(R.string.common_loading)) }
            error != null && text.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                InlineError(Icons.Rounded.Edit, stringResource(R.string.files_read_failed), error!!, onRetry = { load() })
            }
            else -> Column(Modifier.fillMaxSize()) {
                error?.let {
                    Text(it, color = colors.danger, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                }
                androidx.compose.material3.OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        if (!dirty) {
                            dirty = true
                            onDirtyChange(true)
                        }
                        savedFlash = false
                    },
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
                    readOnly = readOnly,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = colors.textPrimary),
                )
            }
        }
    }

    if (conflict) {
        ConfirmDialog(
            title = stringResource(R.string.files_conflict_title),
            message = stringResource(R.string.files_conflict_message),
            confirmLabel = stringResource(R.string.files_conflict_overwrite),
            onConfirm = { conflict = false; save(force = true) },
            onDismiss = {
                conflict = false
                // Non-forced path out: reload to see what changed on disk.
                load()
            },
        )
    }
}

/**
 * 批v180-D: the shared create-with-content flow behind both NewEntrySheet call
 * sites (drill-down browser + 批v180 tree). A multi-MB paste (over the editor's
 * 2MB ceiling) is refused BEFORE the file is created — the caller re-opens the
 * editor at the not-yet-existing path, where the read fails (审查F6: the paste
 * survives only in the caller's recovery seed, and only if the caller seeds
 * one). An outside-root parent refuses with the explicit error (批v176 R2); a
 * failed content save after a successful create re-opens the editor seeded with
 * the pasted text. Recovery lands through [onRecoverInEditor](absPath, seed).
 */
internal suspend fun createEntryWithContent(
    client: CodegClient,
    rootPath: String,
    dir: String,
    name: String,
    isDir: Boolean,
    content: String,
    outsideWorkspaceMsg: String,
    tooLargeMsg: String,
    genericErrorMsg: String,
    onError: (String) -> Unit,
    onRecoverInEditor: (absPath: String, seedText: String?) -> Unit,
) {
    val absNew = dir.let { d -> if (d.endsWith("/")) "$d$name" else "$d/$name" }
    if (!isDir && content.length > MAX_EDIT_CHARS) {
        onError(tooLargeMsg)
        onRecoverInEditor(absNew, null)
        return
    }
    val relDir = relPathOrNull(rootPath, dir)
    if (relDir == null) {
        onError(outsideWorkspaceMsg)
        return
    }
    client.createFileTreeEntry(rootPath, relDir, name, if (isDir) "dir" else "file")
    // A file created WITH content: create returns no etag context, so chain a
    // read-for-edit (fetches a valid etag for the 0-byte file) then a save.
    if (!isDir && content.isNotEmpty()) {
        val relNew = if (relDir.isEmpty()) name else "$relDir/$name"
        try {
            val edit = client.readFileForEdit(rootPath, relNew)
            client.saveFileContent(rootPath, relNew, content, edit.etag)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e.message ?: genericErrorMsg)
            onRecoverInEditor(absNew, content)
        }
    }
}

/**
 * Server tree APIs (create/rename/move, upload `target_path`) take workspace-relative
 * paths with `""` meaning the root — the directory browser hands out absolute paths.
 * Returns `null` when the picked path is outside this workspace.
 */
// fengx.82: Windows 服务器（feng-1）返回 `\` 分隔路径 — 比较统一走 `/` 视图，
// 命中后回传的相对路径也统一用 `/`（服务器的穿越校验按 `/` 切分）。
internal fun relPathOrNull(rootPath: String, absPath: String): String? = when {
    absPath == rootPath -> ""
    absPath.startsWith("$rootPath/") -> absPath.removePrefix("$rootPath/")
    else -> {
        val rootNorm = unifiedPath(rootPath)
        val absNorm = unifiedPath(absPath)
        val prefix = "$rootNorm/"
        if (rootNorm.length > 1 && absNorm.startsWith(prefix)) absNorm.removePrefix(prefix) else null
    }
}

/**
 * 批v178: read-class calls may re-root outside the registered workspace — the
 * server only requires the caller-supplied root to exist and to contain the
 * relative (dot-free) path, so a file outside [rootPath] is read/written at its
 * own parent directory. Returns null when [absPath] sits inside [rootPath]
 * (the normal rooted call applies) or has no sane absolute parent — callers
 * keep the existing outside-workspace error for that. Bulk-write ops (create /
 * upload / move / delete) stay root-anchored by design.
 *
 * fengx.82: Windows 服务器路径（`D:\…`、`\` 分隔）也在收 — 全部归一到 `/` 视图
 * 后切父/名，绝对判定放宽为 POSIX `/` 前缀或盘符 `X:` 前缀；`D:/file.md` 这种
 * 盘根文件的父目录补成 `D:/`。回传的相对路径统一 `/` 分隔。
 */
private fun outsideRootRead(rootPath: String, absPath: String): Pair<String, String>? {
    val rootNorm = unifiedPath(rootPath)
    val absNorm = unifiedPath(absPath)
    if (absPath == rootPath || absNorm.startsWith("$rootNorm/")) return null
    val rawParent = absNorm.substringBeforeLast('/')
    val name = absNorm.substringAfterLast('/')
    val parent = if (rawParent.length == 2 && rawParent[1] == ':') "$rawParent/" else rawParent
    // 审查批v178: dot segments are rejected server-side anyway — keep them
    // from riding a re-rooted call at all (markdown links can carry them).
    val absolute = parent.startsWith("/") || (parent.length >= 2 && parent[1] == ':')
    return if (absolute && name.isNotBlank() && name != "." && name != "..") {
        parent to name
    } else {
        null
    }
}

/** Client cap for the on-device editor — Compose text fields choke far below the server's 50 MB limit. */
private const val MAX_EDIT_CHARS = 2_000_000

/** 批v194 M2 mtime probe caps (D1=C): a dir with more probeable files than this
 *  skips probing entirely (mtime stays null; those files sort to the oldest end). */
private const val PROBE_MAX_FILES = 30
private const val PROBE_MAX_BYTES = 512_000L

/** Extensions the mtime probe never reads (a content fetch for a timestamp is waste). */
private val BINARY_EXTS = setOf(
    "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "icns", "svg",
    "pdf", "zip", "gz", "tar", "7z", "rar", "apk", "ipa",
    "mp3", "wav", "flac", "ogg", "aac", "m4a", "mp4", "mov", "mkv", "avi", "webm",
    "ttf", "otf", "woff", "woff2", "psd", "ai", "sketch", "bin", "so", "dylib", "exe", "dll",
)

/** Dirs always first (alpha among themselves, never flipped); the desc flag
 *  reverses the FILE ordering only. 批v183-C keys: "name" alpha, "size" big-first
 *  (desc default). 批v194 adds "time" (mtime probe, newest-first default, files
 *  without a probed mtime sink to the oldest end) and "type" (extension alpha).
 *  Shared by the drill-down browser and the 批v180 tree. */
internal fun sortItems(
    items: List<DirectoryItem>,
    mode: String = FILE_SORT_MODE_NAME,
    desc: Boolean = false,
): List<DirectoryItem> {
    val fileCmp: Comparator<DirectoryItem> = when (mode) {
        FILE_SORT_MODE_SIZE -> compareBy { it.size ?: 0L }
        FILE_SORT_MODE_TIME ->
            // Unprobed mtime must land at the OLDEST end in both directions:
            // asc keeps MAX_VALUE last; desc (reversed) keeps MIN_VALUE last.
            compareBy { it.mtimeMs ?: if (desc) Long.MIN_VALUE else Long.MAX_VALUE }
        FILE_SORT_MODE_TYPE -> compareBy<DirectoryItem> { it.extOrNull() }.thenBy { it.name.lowercase() }
        else -> compareBy { it.name.lowercase() }
    }
    // Partition comparator: the desc flip applies to FILES ONLY — dirs keep
    // alpha in both directions (`.then()` would flip the dir block too).
    return items.sortedWith(Comparator { a, b ->
        when {
            a.isDir != b.isDir -> if (a.isDir) -1 else 1
            a.isDir -> compareBy<DirectoryItem> { it.name.lowercase() }.compare(a, b)
            else -> (if (desc) fileCmp.reversed() else fileCmp).compare(a, b)
        }
    })
}

/** Lowercased extension (""); directories count as extensionless. */
internal fun DirectoryItem.extOrNull(): String =
    if (isDir) "" else name.substringAfterLast('.', "").lowercase()


/**
 * MIME for the system open-with card (batch v125). Text-ish files map to text/plain so
 * every editor/reader app can take them; only types with real viewers get specific
 * MIMEs; anything unknown falls back to a wildcard MIME so the chooser still
 * appears instead of "no app can open this".
 */
internal fun mimeForOpenWith(name: String): String =
    app.codeg.android.core.designsystem.component.resolveOpenWithMime(name)

/** Shared with the 批v180 tree's row labels (批v184). */
internal fun formatBytes(bytes: Long): String {
    val loc = java.util.Locale.US
    return when {
        bytes >= 1_073_741_824 -> String.format(loc, "%.1f GB", bytes / 1_073_741_824.0)
        bytes >= 1_048_576 -> String.format(loc, "%.1f MB", bytes / 1_048_576.0)
        bytes >= 1024 -> String.format(loc, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

/**
 * 批v180-C: shared file preview/edit host. Owns the edit toggle, dirty tracking
 * and the discard confirmation that used to live inline in [FolderFilesView], so
 * the drill-down browser and the 批v180 tree render files through ONE
 * implementation. Full-screen: callers render it INSTEAD of their listing body
 * (early-return pattern, same as the old inline branches).
 */
@Composable
internal fun FileSurfaceHost(
    client: CodegClient,
    rootPath: String,
    path: String,
    startInEditor: Boolean = false,
    initialText: String? = null,
    onDismiss: () -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(startInEditor) }
    var editorDirty by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }

    // Same path as the in-app chrome: dirty editors ask first, clean ones just close.
    androidx.activity.compose.BackHandler(enabled = true) {
        when {
            editing -> if (editorDirty) confirmDiscard = true else editing = false
            else -> onDismiss()
        }
    }

    if (editing) {
        FileEditorScreen(
            client, rootPath, path,
            onDirtyChange = { editorDirty = it },
            onClose = { editing = false },
            onDirtyClose = { editing = false; confirmDiscard = true },
            initialText = initialText,
        )
    } else {
        FilePreview(
            client, rootPath, path,
            onEdit = { editing = true },
            onDismiss = onDismiss,
        )
    }

    if (confirmDiscard) {
        ConfirmDialog(
            title = stringResource(R.string.files_discard_title),
            message = stringResource(R.string.files_discard_message),
            confirmLabel = stringResource(R.string.files_discard_confirm),
            onConfirm = {
                confirmDiscard = false
                editing = false
            },
            onDismiss = { confirmDiscard = false },
        )
    }
}
