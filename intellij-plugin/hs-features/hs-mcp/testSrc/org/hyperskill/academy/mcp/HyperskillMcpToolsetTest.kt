package org.hyperskill.academy.mcp

import com.intellij.mcpserver.McpToolset
import com.intellij.mcpserver.impl.util.asTools
import org.hyperskill.academy.learning.EduTestCase
import org.junit.Test

/**
 * The MCP server of the IDE finds the tools by reflection and fails on a parameter or a result it can't serialize.
 * This test makes the server's own conversion, so it catches both on every platform the plugin is built for.
 */
class HyperskillMcpToolsetTest : EduTestCase() {
  @Test
  fun `test the server finds the tools`() {
    val toolset = McpToolset.EP.extensionList.filterIsInstance<HyperskillMcpToolset>().single()

    val tools = toolset.asTools()

    assertEquals(
      listOf("hyperskill_check_task", "hyperskill_current_task", "hyperskill_next_step"),
      tools.map { it.descriptor.name }.sorted()
    )
    for (tool in tools) {
      assertTrue("${tool.descriptor.name} has no description", tool.descriptor.description.isNotBlank())
      assertFalse("${tool.descriptor.name} still has margins", tool.descriptor.description.contains("|"))
    }
  }
}
