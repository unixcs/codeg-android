package app.codeg.android.core.designsystem.component

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Subject
import androidx.compose.material.icons.rounded.Toc
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.codeg.android.R
import app.codeg.android.core.datastore.HTML_OPEN_MODE_BROWSER
import app.codeg.android.core.datastore.HTML_OPEN_MODE_FILE
import app.codeg.android.core.datastore.HTML_OPEN_MODE_TEXT
import app.codeg.android.core.designsystem.markdown.OutlineAwareMarkdownBody
import app.codeg.android.core.designsystem.markdown.TappableMarkdownText
import app.codeg.android.core.designsystem.markdown.openUrlExternally
import app.codeg.android.core.designsystem.markdown.outlineEntries
import app.codeg.android.core.designsystem.markdown.parseMarkdownBlocks
import app.codeg.android.core.designsystem.theme.CodegTheme
import app.codeg.android.feature.sessiondetail.DocPreviewKind
import app.codeg.android.feature.sessiondetail.DocPreviewState

/** Persisted share formats (AppSettingsStore.docShareMode). */
internal const val DOC_SHARE_MODE_TEXT = "text"
internal const val DOC_SHARE_MODE_FILE = "file"

/**
 * Full-screen document preview (batch v123): renders a Markdown/HTML/text file
 * opened from a tapped path in the transcript. Header: close · title · share.
 * Body text sits in ONE [SelectionContainer] (no nesting — the review's Telegram
 * model): every character is selectable and copyable here, while the compact
 * timeline keeps its gesture set.
 *
 * The HTML body reuses FolderFilesView's hardened WebView defaults (JS off, no
 * file/content access, network loads blocked) — copied here rather than shared,
 * because that composable is private to the folder screen and promoting it would
 * widen this batch's blast radius. With `loadDataWithBaseURL(null)`, relative
 * resources cannot resolve (nothing is served) — acceptable: the preview targets
 * self-contained AI-written HTML, and deployed pages open in the browser via URL
 * taps instead.
 *
 * 批v197: the header share action opens a 文本/文件 format picker before the
 * system chooser; the last-used format gets a check mark and is persisted by
 * the caller. The body's selection menu remains our own toolbar with 分享所选
 * (reflection-extracted, auto-degrades to the whole doc); the outline moved to
 * the shared MindFS-dims [OutlineAwareMarkdownBody].
 *
 * 批v194 M4: the MindFS 大纲 port — Markdown previews gain a TOC action that
 * pops a compact heading card; tapping a heading scrolls the (block-anchored)
 * body to it. One parse source ([parseMarkdownBlocks]) feeds BOTH the body and
 * the outline, so the outline is fence-safe by construction and can never list
 * a heading the body doesn't render.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocPreviewDialog(
    state: DocPreviewState,
    onDismiss: () -> Unit,
    shareMode: String? = null,
    onShareModePicked: (String) -> Unit = {},
    /** 批v201: 用其他应用打开 for kinds the app can't render (OTHER; PDF when
     *  its bytes failed to load). Null hides the action. */
    onOpenExternally: (() -> Unit)? = null,
    /** 批v201: share a BINARY doc as a real file (streamed from the workspace) —
     *  replaces the text/file picker for PDF/OTHER, whose content string is
     *  meaningless bytes. Null hides the header share for those kinds. */
    onShareFile: (() -> Unit)? = null,
    /** fengx.81: remembered HTML open mode ("browser"/"text"/"file"; null =
     *  ask via the bottom sheet every time). */
    htmlOpenMode: String? = null,
    onHtmlOpenModePicked: (String?) -> Unit = {},
    /** fengx.81: the 打开方式 sheet's 用浏览器打开 for HTML previews. Null
     *  keeps the plain share button (callers without a workspace, etc.). */
    onOpenInBrowser: (() -> Unit)? = null,
) {
    val colors = CodegTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Parse only for Markdown previews — HTML/text bodies skip the wasted pass.
    val blocks = remember(state.content) {
        if (state.kind == DocPreviewKind.MARKDOWN) parseMarkdownBlocks(state.content) else emptyList()
    }
    val hasOutline = remember(blocks) { outlineEntries(blocks).isNotEmpty() }
    var outlineOpen by remember { mutableStateOf(false) }
    // 批v210: Compose foundation keeps a SelectionContainer's selection in an
    // internal registrar with NO public API to clear it from outside (and a tap
    // on blank space never clears it either), so a selected doc keeps its
    // highlight forever and any later touch can re-trigger the toolbar — the
    // "selection won't go away / card pops up at random" report. The proven
    // workaround: recreate the container (new registrar = empty selection) by
    // bumping this key on a blank-area tap; parse cost is absorbed by
    // MarkdownCache and the scroll position survives via the shared scrollState.
    var selectionEpoch by remember(state.content) { mutableStateOf(0) }
    val toolbarState = remember { DocSelectionToolbarState() }
    val toolbar = remember { DocTextToolbar(toolbarState) }
    val clipboard = LocalClipboardManager.current
    val scrollState = rememberScrollState()
    val shareFailedMsg = stringResource(R.string.doc_preview_share_failed)
    val shareTooLongMsg = stringResource(R.string.doc_preview_share_text_too_long)
    // A menu pinned to a stale rect is worse than no menu — hide on scroll.
    LaunchedEffect(scrollState.isScrollInProgress) {
        if (scrollState.isScrollInProgress) toolbarState.hide()
    }
    LaunchedEffect(outlineOpen) {
        if (outlineOpen) {
            toolbarState.hide()
        }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Scaffold(
            containerColor = colors.bg,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            state.title,
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = colors.textPrimary,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.common_close), tint = colors.textSecondary)
                        }
                    },
                    actions = {
                        if (state.kind == DocPreviewKind.MARKDOWN && hasOutline) {
                            IconButton(onClick = {
                                outlineOpen = !outlineOpen
                            }) {
                                Icon(Icons.Rounded.Toc, contentDescription = stringResource(R.string.doc_preview_outline), tint = colors.textSecondary)
                            }
                        }
                        // 批v201: binary kinds share the REAL file (text share of
                        // raw bytes is garbage); renderable kinds keep the
                        // 文本/文件 format picker. fengx.81: HTML swaps the share
                        // menu for the 打开方式 sheet (browser/text/file + remember).
                        if (state.kind == DocPreviewKind.PDF || state.kind == DocPreviewKind.OTHER) {
                            if (onShareFile != null) {
                                IconButton(onClick = onShareFile) {
                                    Icon(
                                        Icons.Rounded.Share,
                                        contentDescription = stringResource(R.string.doc_preview_share),
                                        tint = colors.textSecondary,
                                    )
                                }
                            }
                        } else if (state.kind == DocPreviewKind.HTML && onOpenInBrowser != null) {
                            HtmlOpenButton(
                                fileName = state.title,
                                content = state.content,
                                savedMode = htmlOpenMode,
                                onModePicked = onHtmlOpenModePicked,
                                onOpenInBrowser = onOpenInBrowser,
                            )
                        } else {
                            DocShareButton(
                                fileName = state.title,
                                content = state.content,
                                savedMode = shareMode,
                                onModePicked = onShareModePicked,
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.bg),
                )
            },
        ) { padding ->
            // 批v210: taps that no child consumed (blank space, padding, below
            // the content) deselect — links/text/handles consume their taps and
            // don't reach here.
            Box(
                Modifier
                    .padding(padding)
                    .pointerInput(state.content) {
                        detectTapGestures {
                            toolbarState.hide()
                            selectionEpoch++
                        }
                    },
            ) {
                // 批v201: PDF/OTHER are IMAGE/escape-hatch bodies — no selection
                // toolbar, no SelectionContainer (selecting garbage bytes was the
                // bug being fixed).
                when (state.kind) {
                    DocPreviewKind.PDF -> PdfPagesPreview(
                        pdfFile = state.pdfFile,
                        onOpenExternally = onOpenExternally,
                    )

                    DocPreviewKind.OTHER -> DocUnsupportedPanel(
                        message = stringResource(R.string.doc_preview_unsupported_title),
                        onOpenExternally = onOpenExternally,
                    )

                    else -> CompositionLocalProvider(LocalTextToolbar provides toolbar) {
                        key(selectionEpoch) {
                        SelectionContainer(Modifier.fillMaxSize()) {
                            when (state.kind) {
                                DocPreviewKind.MARKDOWN -> OutlineAwareMarkdownBody(
                                    content = state.content,
                                    outlineOpen = outlineOpen,
                                    onDismissOutline = { outlineOpen = false },
                                    scrollState = scrollState,
                                )

                                DocPreviewKind.HTML -> DocHtmlPreview(state.content)

                                else -> Column(
                                    Modifier
                                        .fillMaxSize()
                                        .verticalScroll(scrollState)
                                        .padding(14.dp),
                                ) {
                                    TappableMarkdownText(
                                        raw = state.content,
                                        style = TextStyle(
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.sp,
                                            lineHeight = 18.sp,
                                            color = colors.textPrimary,
                                        ),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                        }
                    }
                }
                if (state.kind != DocPreviewKind.PDF && state.kind != DocPreviewKind.OTHER) {
                    DocSelectionToolbarHost(
                        state = toolbarState,
                        onShareSelection = {
                            // 拍板 2B: the selection types are Kotlin-internal in
                            // foundation 1.7, so the public door is the toolbar's
                            // copy callback — invoke it, read the clipboard back,
                            // and degrade to the whole doc when it didn't change.
                            val copy = toolbarState.menu?.onCopy
                            scope.launch {
                                val before = clipboard.getText()?.text
                                copy?.invoke()
                                val after = clipboard.getText()?.text
                                val picked = after?.takeIf { it.isNotBlank() && after != before }
                                val outcome = shareDocument(context, state.title, picked ?: state.content, asFile = false)
                                showShareOutcome(context, outcome, shareFailedMsg, shareTooLongMsg)
                            }
                        },
                        onShareAll = {
                            scope.launch {
                                val outcome = shareDocument(context, state.title, state.content, asFile = false)
                                showShareOutcome(context, outcome, shareFailedMsg, shareTooLongMsg)
                            }
                        },
                    )
                }
            }
        }
    }
}

/**
 * Header share action shared by the session artifact preview and the file
 * browser preview. A tap first opens the format picker — "text" or "file" —
 * because the old direct-share path made the receiving app's behavior a
 * surprise. The last picked format gets a check mark; the actual system
 * chooser is launched only after the user chooses.
 */
@Composable
internal fun DocShareButton(
    fileName: String,
    content: String,
    savedMode: String?,
    onModePicked: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = CodegTheme.colors
    val scope = rememberCoroutineScope()
    var menuOpen by remember { mutableStateOf(false) }
    val shareFailedMsg = stringResource(R.string.doc_preview_share_failed)
    val shareTooLongMsg = stringResource(R.string.doc_preview_share_text_too_long)
    val selectedMode = savedMode?.takeIf { it == DOC_SHARE_MODE_TEXT || it == DOC_SHARE_MODE_FILE }
    Box(modifier) {
        IconButton(onClick = { menuOpen = true }) {
            Icon(
                Icons.Rounded.Share,
                contentDescription = stringResource(R.string.doc_preview_share),
                tint = colors.textSecondary,
            )
        }
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
        ) {
            Text(
                stringResource(R.string.doc_preview_share_mode_title),
                fontSize = 11.sp,
                color = colors.textTertiary,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
            )
            ShareModeMenuItem(
                label = stringResource(R.string.doc_preview_share_as_text),
                checked = selectedMode == DOC_SHARE_MODE_TEXT,
            ) {
                menuOpen = false
                onModePicked(DOC_SHARE_MODE_TEXT)
                scope.launch {
                    val outcome = shareDocument(context, fileName, content, asFile = false)
                    showShareOutcome(context, outcome, shareFailedMsg, shareTooLongMsg)
                }
            }
            ShareModeMenuItem(
                label = stringResource(R.string.doc_preview_share_as_file),
                checked = selectedMode == DOC_SHARE_MODE_FILE,
            ) {
                menuOpen = false
                onModePicked(DOC_SHARE_MODE_FILE)
                scope.launch {
                    val outcome = shareDocument(context, fileName, content, asFile = true)
                    showShareOutcome(context, outcome, shareFailedMsg, shareTooLongMsg)
                }
            }
        }
    }
}

@Composable
private fun ShareModeMenuItem(label: String, checked: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        trailingIcon = if (checked) {
            {
                Icon(
                    Icons.Rounded.Check,
                    contentDescription = null,
                    tint = CodegTheme.colors.accent,
                    modifier = Modifier.size(18.dp),
                )
            }
        } else {
            null
        },
        onClick = onClick,
    )
}

/**
 * fengx.81: the HTML preview's open/share entry. Tap: a remembered mode
 * executes directly; otherwise the 打开方式 bottom sheet asks. Long-press
 * always opens the sheet, so a remembered choice can be changed or reset to
 * ask-every-time (uncheck 记住我的选择). Picking an option persists the mode
 * when the checkbox is checked and clears it when not.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun HtmlOpenButton(
    fileName: String,
    content: String,
    savedMode: String?,
    onModePicked: (String?) -> Unit,
    onOpenInBrowser: () -> Unit,
) {
    val context = LocalContext.current
    val colors = CodegTheme.colors
    val scope = rememberCoroutineScope()
    var sheetOpen by remember { mutableStateOf(false) }
    val shareFailedMsg = stringResource(R.string.doc_preview_share_failed)
    val shareTooLongMsg = stringResource(R.string.doc_preview_share_text_too_long)

    fun execute(mode: String, keepChoice: Boolean) {
        onModePicked(if (keepChoice) mode else null)
        when (mode) {
            HTML_OPEN_MODE_BROWSER -> onOpenInBrowser()
            HTML_OPEN_MODE_TEXT -> scope.launch {
                val outcome = shareDocument(context, fileName, content, asFile = false)
                showShareOutcome(context, outcome, shareFailedMsg, shareTooLongMsg)
            }
            HTML_OPEN_MODE_FILE -> scope.launch {
                val outcome = shareDocument(context, fileName, content, asFile = true)
                showShareOutcome(context, outcome, shareFailedMsg, shareTooLongMsg)
            }
        }
    }

    Box {
        Icon(
            Icons.Rounded.Share,
            contentDescription = stringResource(R.string.doc_preview_share),
            tint = colors.textSecondary,
            modifier = Modifier
                .clip(CircleShape)
                .size(48.dp)
                .combinedClickable(
                    onClickLabel = stringResource(R.string.doc_preview_html_sheet_title),
                    onLongClickLabel = stringResource(R.string.doc_preview_html_sheet_title),
                    onClick = {
                        val mode = savedMode
                        if (mode == null) sheetOpen = true else execute(mode, keepChoice = true)
                    },
                    onLongClick = { sheetOpen = true },
                )
                .padding(12.dp),
        )
        if (sheetOpen) {
            var keepChoice by remember { mutableStateOf(savedMode != null) }
            ModalBottomSheet(onDismissRequest = { sheetOpen = false }) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .padding(bottom = 24.dp),
                ) {
                    Text(
                        stringResource(R.string.doc_preview_html_sheet_title),
                        fontSize = 13.sp,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 8.dp),
                    )
                    HtmlOpenOption(Icons.Rounded.Public, stringResource(R.string.doc_preview_html_browser)) {
                        sheetOpen = false
                        execute(HTML_OPEN_MODE_BROWSER, keepChoice)
                    }
                    HtmlOpenOption(Icons.Rounded.Subject, stringResource(R.string.doc_preview_share_as_text)) {
                        sheetOpen = false
                        execute(HTML_OPEN_MODE_TEXT, keepChoice)
                    }
                    HtmlOpenOption(Icons.AutoMirrored.Rounded.InsertDriveFile, stringResource(R.string.doc_preview_share_as_file)) {
                        sheetOpen = false
                        execute(HTML_OPEN_MODE_FILE, keepChoice)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { keepChoice = !keepChoice }
                            .padding(horizontal = 8.dp),
                    ) {
                        Checkbox(checked = keepChoice, onCheckedChange = { keepChoice = it })
                        Text(
                            stringResource(R.string.doc_preview_html_remember),
                            fontSize = 13.sp,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HtmlOpenOption(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = CodegTheme.colors.textSecondary,
            modifier = Modifier.size(22.dp),
        )
        Text(
            label,
            fontSize = 15.sp,
            color = CodegTheme.colors.textPrimary,
            modifier = Modifier.padding(start = 14.dp),
        )
    }
}

/**
 * HTML in the same locked-down WebView FolderFilesView uses (defaults copied, see
 * class kdoc), with two deliberate additions:
 * - http(s) navigations open in the browser instead of being swallowed — a
 *   report that links out still works.
 * - fengx.81: pinch zoom always available — the WebView's built-in zoom
 *   controls are enabled (no ± overlay) and [relaxViewportForZoom] rewrites
 *   the report's own `user-scalable=no` / `maximum-scale` restrictions, which
 *   AI-written reports ship often. No androidx.webkit needed: the viewport is
 *   the only mechanism that can disable zoom, and we own the HTML string.
 */
@Composable
private fun DocHtmlPreview(html: String) {
    val context = LocalContext.current
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            android.webkit.WebView(ctx).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                settings.mediaPlaybackRequiresUserGesture = true
                settings.setSupportZoom(true)
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: android.webkit.WebView,
                        request: android.webkit.WebResourceRequest,
                    ): Boolean {
                        val url = request.url.toString()
                        if (url.startsWith("http://") || url.startsWith("https://")) {
                            runCatching { openUrlExternally(context, url) }
                        }
                        return true
                    }
                }
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                loadDataWithBaseURL(null, relaxViewportForZoom(html), "text/html", "utf-8", null)
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}

/**
 * fengx.81: rewrite the report's viewport restrictions so pinch zoom is
 * always available. Only these two attributes are touched — the rest of the
 * viewport (initial-scale, width) is preserved, and reports without a
 * viewport meta pass through unchanged.
 */
private fun relaxViewportForZoom(html: String): String =
    html.replace(
        Regex("""user-scalable\s*=\s*["']?no["']?""", RegexOption.IGNORE_CASE),
        "user-scalable=yes",
    ).replace(
        Regex("""maximum-scale\s*=\s*["']?[\d.]+["']?""", RegexOption.IGNORE_CASE),
        "maximum-scale=10",
    )

/**
 * 批v201 (Bug B): in-app PDF preview on the PLATFORM renderer
 * ([android.graphics.pdf.PdfRenderer]) — zero new dependencies, pages painted
 * as bitmaps in a lazy column so only visible pages cost memory. The bytes are
 * streamed to cache by the caller; [pdfFile] null means still downloading.
 * Render/open failures fall back to the open-with escape hatch.
 */
private const val PDF_MAX_PREVIEW_PAGES = 60
private const val PDF_PAGE_RENDER_WIDTH = 1080
/** 批v201 (R16): PdfRenderer itself errors on a page taller than its internal
 *  limits; clamp the derived bitmap height so a pathological page (tiny width ×
 *  huge height) can't allocate gigabytes. */
private const val PDF_PAGE_MAX_HEIGHT = 10000

@Composable
private fun PdfPagesPreview(
    pdfFile: String?,
    onOpenExternally: (() -> Unit)?,
) {
    val colors = CodegTheme.colors
    if (pdfFile == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = colors.accent)
                Text(
                    stringResource(R.string.doc_preview_pdf_loading),
                    fontSize = 12.sp,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
        return
    }
    val renderer = remember(pdfFile) {
        runCatching {
            val fd = android.os.ParcelFileDescriptor.open(
                java.io.File(pdfFile),
                android.os.ParcelFileDescriptor.MODE_READ_ONLY,
            )
            android.graphics.pdf.PdfRenderer(fd)
        }.getOrNull()
    }
    // R16 🟠5: PdfRenderer is not thread-safe — page rendering moves OFF the main
    // thread but stays serialized through this gate, so concurrent visible pages
    // can never interleave openPage/render calls.
    val renderGate = remember(pdfFile) { kotlinx.coroutines.sync.Mutex() }
    DisposableEffect(pdfFile) {
        onDispose { runCatching { renderer?.close() } }
    }
    val shown = renderer?.let { it.pageCount.takeIf { c -> c > 0 }?.let { c -> minOf(c, PDF_MAX_PREVIEW_PAGES) } }
    if (renderer == null || shown == null) {
        DocUnsupportedPanel(
            message = stringResource(R.string.doc_preview_pdf_render_failed),
            onOpenExternally = onOpenExternally,
        )
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(shown) { index ->
            PdfPageImage(
                renderer = renderer,
                renderGate = renderGate,
                index = index,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        if (renderer.pageCount > PDF_MAX_PREVIEW_PAGES) {
            item {
                Text(
                    stringResource(R.string.doc_preview_pdf_page_limit, PDF_MAX_PREVIEW_PAGES),
                    fontSize = 12.sp,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(14.dp),
                )
            }
        }
    }
}

/** One rendered page. Decoding runs on Dispatchers.Default under [renderGate]
 *  (serial — the renderer is not thread-safe); the placeholder keeps the page's
 *  A4-ish aspect while decoding, and a failed page shows a "can't render" mark
 *  instead of spinning forever (R16 🟡6: hostile/degenerate pages used to wedge
 *  as an eternal spinner). */
private class PdfPageResult {
    var bitmap: android.graphics.Bitmap? = null
    var failed = false
}

@Composable
private fun PdfPageImage(
    renderer: android.graphics.pdf.PdfRenderer,
    renderGate: kotlinx.coroutines.sync.Mutex,
    index: Int,
    modifier: Modifier = Modifier,
) {
    val result by produceState<PdfPageResult?>(initialValue = null, key1 = index) {
        value = runCatching {
            renderGate.withLock {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    val page = renderer.openPage(index)
                    try {
                        val width = PDF_PAGE_RENDER_WIDTH
                        // R16 🟡6: width 0 → Infinity → Int.MAX_VALUE bitmap; a
                        // receipt-strip page → an absurd allocation. Clamp both.
                        val height = (page.height.toFloat() / page.width.toFloat() * width)
                            .toInt().coerceIn(1, PDF_PAGE_MAX_HEIGHT)
                        android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888).also { bmp ->
                            bmp.eraseColor(android.graphics.Color.WHITE)
                            page.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        }
                    } finally {
                        page.close()
                    }
                }
            }
        }.fold(
            onSuccess = { PdfPageResult().apply { bitmap = it } },
            onFailure = { PdfPageResult().apply { failed = true } },
        )
    }
    val page = result
    val bmp = page?.bitmap
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            modifier = modifier,
        )
    } else if (page?.failed == true) {
        Box(
            modifier.aspectRatio(0.707f),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(R.string.doc_preview_pdf_page_failed),
                fontSize = 12.sp,
                color = CodegTheme.colors.textTertiary,
            )
        }
    } else {
        Box(
            modifier.aspectRatio(0.707f),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                color = CodegTheme.colors.accent,
                strokeWidth = 2.dp,
            )
        }
    }
}

/** 批v201: the OTHER-kind body — a friendly notice plus the open-with escape
 *  hatch, replacing the old monospace dump of raw binary bytes. */
@Composable
private fun DocUnsupportedPanel(
    message: String,
    onOpenExternally: (() -> Unit)?,
) {
    val colors = CodegTheme.colors
    Box(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                message,
                fontSize = 14.sp,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            if (onOpenExternally != null) {
                Button(
                    onClick = onOpenExternally,
                    modifier = Modifier.padding(top = 16.dp),
                ) {
                    Icon(
                        Icons.Rounded.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        stringResource(R.string.doc_preview_open_with),
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }
    }
}

private const val SHARE_TEXT_LIMIT = 100_000

internal enum class DocShareOutcome {
    TEXT,
    FILE,
    TEXT_TOO_LONG_AS_FILE,
    FAILED,
}

private data class SharePlan(
    val intent: Intent,
    val outcome: DocShareOutcome,
)

private fun showShareOutcome(
    context: Context,
    outcome: DocShareOutcome,
    failedMessage: String,
    tooLongMessage: String,
) {
    val message = when (outcome) {
        DocShareOutcome.FAILED -> failedMessage
        DocShareOutcome.TEXT_TOO_LONG_AS_FILE -> tooLongMessage
        else -> return
    }
    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
}

/**
 * Share in one of two shapes (批v197): text goes as EXTRA_TEXT (the receiving
 * chat app shows it inline — Deepseek/豆包 read it directly); file mode writes
 * the full content into the FileProvider cache and sends a read-granted URI.
 * The URI is mirrored into ClipData because several share targets (including
 * some chat apps) only read the stream from there. The authority MUST be
 * `${applicationId}.fileprovider` — the fork's per-variant applicationId
 * suffixes make a literal authority collide on dual installs.
 */
internal suspend fun shareDocument(
    context: Context,
    fileName: String,
    content: String,
    asFile: Boolean = false,
): DocShareOutcome {
    val plan = try {
        buildShareIntent(context, fileName, content, asFile)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        return DocShareOutcome.FAILED
    }
    val chooser = Intent.createChooser(plan.intent, null).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        plan.intent.clipData?.let { clipData = it }
    }
    return runCatching { context.startActivity(chooser) }
        .fold({ plan.outcome }, { DocShareOutcome.FAILED })
}

private suspend fun buildShareIntent(
    context: Context,
    fileName: String,
    content: String,
    asFile: Boolean,
): SharePlan =
    if (!asFile && content.length <= SHARE_TEXT_LIMIT) {
        SharePlan(
            Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, fileName)
                .putExtra(Intent.EXTRA_TITLE, fileName)
                .putExtra(Intent.EXTRA_TEXT, content),
            DocShareOutcome.TEXT,
        )
    } else {
        val dir = java.io.File(context.cacheDir, "shared").apply { mkdirs() }
        // The share cache is best-effort and must not grow forever. Keep files
        // for 24h: a receiver may read the URI asynchronously after the chooser
        // closes, so immediate deletion would break the share.
        withContext(Dispatchers.IO) { pruneOldShareDirs(dir) }
        val safeName = safeShareFileName(fileName)
        // A unique subdirectory keeps two same-named docs from overwriting each
        // other while a receiver is still reading the first URI.
        val shareDir = java.io.File(dir, java.util.UUID.randomUUID().toString()).apply { mkdirs() }
        val file = java.io.File(shareDir, safeName)
        withContext(Dispatchers.IO) { file.writeText(content) }
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context,
            context.packageName + ".fileprovider",
            file,
        )
        SharePlan(
            Intent(Intent.ACTION_SEND)
                .setType(resolveShareFileMime(fileName))
                .putExtra(Intent.EXTRA_SUBJECT, fileName)
                .putExtra(Intent.EXTRA_TITLE, fileName)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .apply { clipData = ClipData.newRawUri(safeName, uri) }
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            if (asFile) DocShareOutcome.FILE else DocShareOutcome.TEXT_TOO_LONG_AS_FILE,
        )
    }

internal fun pruneOldShareDirs(sharedRoot: java.io.File) {
    val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
    sharedRoot.listFiles()
        ?.filter { it.isDirectory && it.lastModified() < cutoff }
        ?.forEach { it.deleteRecursively() }
}

/**
 * "Share as file" must be received as an attachment, not rendered inline.
 * Text-ish types therefore use the generic binary MIME; receivers that accept
 * documents show a file (with the original extension preserved) instead of a
 * plain-text bubble. Real media/PDF keep their specific MIME so the receiving
 * app can still recognize and preview them.
 */
internal fun resolveShareFileMime(name: String): String =
    resolveOpenWithMime(name).let { mime ->
        if (mime.startsWith("text/")) "application/octet-stream" else mime
    }

/** Keep the cache path inside `shared/`; never let a display name become `..`.
 *  R16: bidi control chars (U+202A-E, U+2066-9) are stripped too — they survive
 *  the C0 filter and could visually disguise the name in the share sheet. */
internal fun safeShareFileName(fileName: String): String {
    val base = fileName.substringAfterLast('/').substringAfterLast('\\').trim()
        .replace(Regex("[\\u0000-\\u001F\\u202A-\\u202E\\u2066-\\u2069/\\\\]"), "_")
        .trimEnd('.', ' ')
    if (base.isEmpty() || base == "." || base == "..") return "document.txt"

    val extension = base.substringAfterLast('.', "")
        .takeIf { it.isNotEmpty() && it.length <= 12 && it.all(Char::isLetterOrDigit) }
    val suffix = extension?.let { ".$it" }.orEmpty()
    if (base.codePointCount(0, base.length) <= MAX_SHARE_NAME_CODE_POINTS) return base

    val headLimit = (MAX_SHARE_NAME_CODE_POINTS - suffix.codePointCount(0, suffix.length)).coerceAtLeast(1)
    val head = truncateCodePoints(base, headLimit).trimEnd('.', ' ').ifEmpty { "document" }
    return head + suffix
}

private const val MAX_SHARE_NAME_CODE_POINTS = 60

private fun truncateCodePoints(value: String, maxCodePoints: Int): String {
    if (value.codePointCount(0, value.length) <= maxCodePoints) return value
    return value.substring(0, value.offsetByCodePoints(0, maxCodePoints))
}
