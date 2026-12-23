package app.codeg.android.feature.projects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** fengx.82: Windows 服务器路径（`\` 分隔、盘符前缀）也要落到工作区相对坐标。 */
class FolderRelPathTest {

    @Test
    fun `posix paths behave as before`() {
        assertEquals("", relPathOrNull("/ws", "/ws"))
        assertEquals("a/b.md", relPathOrNull("/ws", "/ws/a/b.md"))
        assertNull(relPathOrNull("/ws", "/other/a.md"))
    }

    @Test
    fun `windows backslash paths resolve against the backslash root`() {
        assertEquals("ROUTE.md", relPathOrNull("D:\\mnt\\929", "D:\\mnt\\929\\ROUTE.md"))
        assertEquals(
            "50-基建/个体户税务/户档案.md",
            relPathOrNull("D:\\mnt\\929", "D:\\mnt\\929\\50-基建\\个体户税务\\户档案.md"),
        )
        assertNull(relPathOrNull("D:\\mnt\\929", "D:\\other\\a.md"))
    }

    @Test
    fun `mixed separators still match`() {
        assertEquals("ROUTE.md", relPathOrNull("D:\\mnt\\929", "D:/mnt/929/ROUTE.md"))
    }
}
