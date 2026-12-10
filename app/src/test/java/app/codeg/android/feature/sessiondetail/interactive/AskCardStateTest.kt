package app.codeg.android.feature.sessiondetail.interactive

import app.codeg.android.core.model.QuestionAnswerItem
import app.codeg.android.core.model.QuestionOption
import app.codeg.android.core.model.QuestionSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AskCardStateTest {

    private fun single(id: String, vararg labels: String) = QuestionSpec(
        id = id,
        question = "q",
        options = labels.map { QuestionOption(it) },
    )

    private fun multi(id: String, vararg labels: String) = QuestionSpec(
        id = id,
        question = "q",
        multiSelect = true,
        options = labels.map { QuestionOption(it) },
    )

    @Test
    fun `single select holds at most one choice and toggles off`() {
        val q = single("q1", "A", "B")
        val selections = mutableMapOf<String, Set<String>>()
        toggleSelection(q, selections, "A")
        assertEquals(setOf("A"), selections["q1"])
        toggleSelection(q, selections, "B")
        assertEquals(setOf("B"), selections["q1"])
        toggleSelection(q, selections, "B")
        assertEquals(emptySet<String>(), selections["q1"])
    }

    @Test
    fun `multi select accumulates and drops`() {
        val q = multi("q2", "A", "B")
        val selections = mutableMapOf<String, Set<String>>()
        toggleSelection(q, selections, "A")
        toggleSelection(q, selections, "B")
        assertEquals(setOf("A", "B"), selections["q2"])
        toggleSelection(q, selections, "A")
        assertEquals(setOf("B"), selections["q2"])
    }

    @Test
    fun `a question is answered by a real choice or a non-blank other`() {
        val q = single("q3", "A")
        val selections = mutableMapOf<String, Set<String>>()
        val other = mutableMapOf<String, String>()
        assertFalse(isAnswered(q, selections, other))
        toggleSelection(q, selections, OTHER_KEY)
        assertFalse(isAnswered(q, selections, other)) // other chosen but blank
        other["q3"] = "  "
        assertFalse(isAnswered(q, selections, other))
        other["q3"] = "自定义答案"
        assertTrue(isAnswered(q, selections, other))
        toggleSelection(q, selections, "A")
        assertTrue(isAnswered(q, selections, other))
    }

    @Test
    fun `buildAnswer echoes ids with real labels plus trimmed other text`() {
        // "other" text is only appended when OTHER_KEY itself is selected, so qa
        // must be multi-select to carry a real choice AND an other entry at once.
        val a = multi("qa", "A", "B")
        val b = multi("qb", "X", "Y")
        val selections = mapOf("qa" to setOf("B", OTHER_KEY), "qb" to setOf(OTHER_KEY, "X"))
        val otherText = mapOf("qa" to "  龙哥原话  ", "qb" to "")
        val answer = buildAnswer(listOf(a, b), selections, otherText)
        assertEquals(
            listOf(
                QuestionAnswerItem("qa", listOf("B", "龙哥原话")),
                QuestionAnswerItem("qb", listOf("X")),
            ),
            answer.answers,
        )
        assertFalse(answer.declined)
    }
}
