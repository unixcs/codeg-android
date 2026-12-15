package app.codeg.android

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the DI-graph gap that crashed every fengx.68–70 cold start.
 *
 * OtaPromptViewModel (批v209) shipped with an `@Inject constructor` but no
 * `@HiltViewModel`: Hilt generates no factory for such a class, so
 * `hiltViewModel()` falls back to the default factory, which reflectively
 * demands a no-arg constructor — `NoSuchMethodException: <init> []` on the
 * very first composition frame, before any screen could render. Because the
 * update dialog lives at the app root, the app was unbootable and could not
 * even self-update its way out.
 *
 * The annotation gap is invisible to compilation and Verify's unit tests, so
 * this source scan is the CI-level net: every `class X ... : ViewModel()`
 * declared in main source must carry `@HiltViewModel` within the annotation
 * window above its declaration. A ViewModel that is deliberately
 * hand-instantiated (never resolved through Hilt) must be added to
 * [EXEMPT] with a comment explaining why.
 */
class HiltViewModelCoverageTest {

    private fun locateMainSourceRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            val candidate = dir?.resolve("src/main/java")
            if (candidate != null && candidate.isDirectory) return candidate
            dir = dir?.parentFile
        }
        error("src/main/java not found from user.dir=${System.getProperty("user.dir")}")
    }

    /**
     * Matches `class Name(…): ViewModel()` declarations at line start — the
     * colon-supertype clause is on the class's first line in this codebase,
     * and `[^\n]*` keeps multiline constructors covered by matching the one
     * header line. `abstract`/`open`/`sealed` bases are deliberately excluded:
     * Hilt never instantiates them directly, only their concrete subclasses.
     */
    private val viewModelDecl = Regex("(?m)^class\\s+(\\w+)[^\\n]*\\bViewModel\\(\\)\\s*[{:]")

    /**
     * Annotations + KDoc live directly above the class keyword; 600 chars
     * spans every header in this codebase (verified: the widest is
     * ConfigSyncViewModel's multi-line constructor, still under it).
     */
    private val annotationWindowChars = 600

    /** Hand-instantiated (non-Hilt) ViewModels, if any ever appear, go here. */
    private val exempt = emptySet<String>()

    @Test
    fun everyInjectableViewModelCarriesHiltViewModel() {
        val root = locateMainSourceRoot()
        val offenders = mutableListOf<String>()
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val source = file.readText()
                for (match in viewModelDecl.findAll(source)) {
                    val name = match.groupValues[1]
                    if (name in exempt) continue
                    val start = match.range.first
                    val window = source.substring(maxOf(0, start - annotationWindowChars), start)
                    if ("@HiltViewModel" !in window) {
                        offenders += "${file.relativeTo(root).path} :: $name"
                    }
                }
            }
        assertTrue(
            "ViewModel(s) missing @HiltViewModel — hiltViewModel() resolves no factory, " +
                "falls back to no-arg reflection and crashes every cold start " +
                "(the fengx.68–70 unbootable-release regression class): $offenders",
            offenders.isEmpty(),
        )
    }
}
