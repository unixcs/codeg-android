package app.codeg.android.core.designsystem.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkspaceOpenTargetTest {

    @Test
    fun `nested artifact keeps the workspace root and full relative path`() {
        assertEquals(
            WorkspaceOpenTarget("/workspace/project", "out/demo.mp4"),
            resolveWorkspaceOpenTarget("/workspace/project", "/workspace/project/out/demo.mp4"),
        )
        assertEquals(
            WorkspaceOpenTarget("/workspace/project", "a/b/c.mp3"),
            resolveWorkspaceOpenTarget("/workspace/project/", "/workspace/project/a/b/c.mp3"),
        )
    }

    @Test
    fun `artifact outside the workspace re-roots at its parent`() {
        assertEquals(
            WorkspaceOpenTarget("/tmp/render", "demo.mp4"),
            resolveWorkspaceOpenTarget("/workspace/project", "/tmp/render/demo.mp4"),
        )
    }

    @Test
    fun `relative artifact resolves against the workspace`() {
        assertEquals(
            WorkspaceOpenTarget("/workspace/project", "out/demo.mp4"),
            resolveWorkspaceOpenTarget("/workspace/project", "./out/demo.mp4"),
        )
    }

    @Test
    fun `traversal and unusable names are rejected`() {
        assertNull(resolveWorkspaceOpenTarget("/workspace/project", "/workspace/project/../secret.mp4"))
        assertNull(resolveWorkspaceOpenTarget("/workspace/project", "../secret.mp4"))
        assertNull(resolveWorkspaceOpenTarget("/workspace/project", "/workspace/project/out/.."))
        assertNull(resolveWorkspaceOpenTarget("", "/workspace/project/out/demo.mp4"))
    }

    // fengx.82: Windows 服务器（feng-1）— `\` 分隔与盘符前缀的路径三连 bug。

    @Test
    fun `windows nested artifact keeps the workspace root`() {
        assertEquals(
            WorkspaceOpenTarget("D:\\mnt\\Projects\\929", "ROUTE.md"),
            resolveWorkspaceOpenTarget("D:\\mnt\\Projects\\929", "D:\\mnt\\Projects\\929\\ROUTE.md"),
        )
        assertEquals(
            WorkspaceOpenTarget("D:\\mnt\\Projects\\929", "50-基建/个体户税务/户档案.md"),
            resolveWorkspaceOpenTarget(
                "D:\\mnt\\Projects\\929",
                "D:\\mnt\\Projects\\929\\50-基建\\个体户税务\\户档案.md",
            ),
        )
    }

    @Test
    fun `mixed separators still match the workspace prefix`() {
        assertEquals(
            WorkspaceOpenTarget("D:\\mnt\\Projects\\929", "ROUTE.md"),
            resolveWorkspaceOpenTarget("D:\\mnt\\Projects\\929", "D:/mnt/Projects/929/ROUTE.md"),
        )
    }

    @Test
    fun `windows artifact outside the workspace re-roots at its parent`() {
        assertEquals(
            WorkspaceOpenTarget("D:/tmp/render", "demo.mp4"),
            resolveWorkspaceOpenTarget("D:\\workspace\\project", "D:\\tmp\\render\\demo.mp4"),
        )
        assertEquals(
            WorkspaceOpenTarget("D:/", "demo.mp4"),
            resolveWorkspaceOpenTarget("D:\\workspace", "D:\\demo.mp4"),
        )
    }

    @Test
    fun `windows traversal is rejected`() {
        assertNull(resolveWorkspaceOpenTarget("D:\\ws", "D:\\ws\\..\\secret.md"))
        assertNull(resolveWorkspaceOpenTarget("D:\\ws", "..\\secret.md"))
        assertNull(resolveWorkspaceOpenTarget("D:\\ws", "D:\\ws\\sub\\.."))
    }

    @Test
    fun `lastPathSegment honors both separators`() {
        assertEquals("ROUTE.md", lastPathSegment("D:\\mnt\\929\\ROUTE.md"))
        assertEquals("demo.mp4", lastPathSegment("/tmp/render/demo.mp4"))
        assertEquals("ROUTE.md", lastPathSegment("D:/mnt/929/ROUTE.md"))
    }
}
