package org.hyperskill.academy.assistant.agent

import com.intellij.testFramework.UsefulTestCase
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText

class AgentSearchTest : UsefulTestCase() {
  private val root: Path by lazy { Files.createTempDirectory("agents") }

  override fun tearDown() {
    try {
      root.toFile().deleteRecursively()
    }
    finally {
      super.tearDown()
    }
  }

  @Test
  fun `test the first folder with the program wins`() {
    val empty = root.resolve("empty").createDirectories()
    val first = FakeAgents.createScript(root.resolve("first"), AgentType.CODEX)
    FakeAgents.createScript(root.resolve("second"), AgentType.CODEX)

    val search = AgentsInFolders { listOf(root.resolve("missing"), empty, first.parent, root.resolve("second")) }
    assertEquals(first.toString(), search.find(AgentType.CODEX, null)?.path)
    assertNull(search.find(AgentType.CLAUDE, null))
  }

  @Test
  fun `test the launcher of VS Code is not GitHub Copilot`() {
    val launchers = listOf(root.resolve("VS Code/bin/copilot-shim"), root.resolve("globalStorage/github.copilot-chat/copilotCli"))
    for (folder in launchers) FakeAgents.createScript(folder, AgentType.COPILOT)
    assertNull(AgentsInFolders { launchers }.find(AgentType.COPILOT, null))

    val copilot = FakeAgents.createScript(root.resolve("npm"), AgentType.COPILOT)
    assertEquals(copilot.toString(), AgentsInFolders { launchers + listOf(copilot.parent) }.find(AgentType.COPILOT, null)?.path)
  }

  @Test
  fun `test the path that the person has given`() {
    val inFolder = FakeAgents.createScript(root.resolve("folder"), AgentType.CLAUDE)
    val given = Files.copy(inFolder, root.resolve("my-claude" + inFolder.fileName.toString().removePrefix("claude")))
    val search = AgentsInFolders { listOf(inFolder.parent) }

    assertEquals(given.toString(), search.find(AgentType.CLAUDE, given.toString())?.path)
    // A wrong path must not be replaced silently with another program
    for (wrong in listOf(root.resolve("nothing").toString(), root.toString(), "claude", "a\u0000b")) {
      assertNull(wrong, search.find(AgentType.CLAUDE, wrong))
    }
  }

  @Test
  fun `test rules are written again only when they change`() {
    val file = AgentProgram.writeRules(AgentType.CLAUDE, "rules", "one")
    assertEquals("one", file.readText())
    assertEquals(file, AgentProgram.writeRules(AgentType.CLAUDE, "rules", "two"))
    assertEquals("two", file.readText())
    assertFalse(file == AgentProgram.writeRules(AgentType.CODEX, "rules", "three"))
    assertEquals("two", file.readText())
    // The judge of the replies is started next to the assistant
    assertFalse(file == AgentProgram.writeRules(AgentType.CLAUDE, "judge", "four"))
    assertEquals("two", file.readText())
  }
}
