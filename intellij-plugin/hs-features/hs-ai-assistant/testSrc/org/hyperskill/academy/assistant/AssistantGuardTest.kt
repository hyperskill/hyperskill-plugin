package org.hyperskill.academy.assistant

import org.hyperskill.academy.assistant.agent.AgentType
import org.hyperskill.academy.assistant.messages.EduAssistantBundle
import org.hyperskill.academy.assistant.model.ChatMessage
import org.hyperskill.academy.assistant.model.CodeLocation
import org.hyperskill.academy.assistant.model.HintMark
import org.hyperskill.academy.assistant.model.QuickReply
import org.junit.Test

/**
 * The check of the replies on the way from an agent to the chat. The agent is a program that only pretends to be one, see
 * [org.hyperskill.academy.assistant.agent.FakeAgent]: it judges the replies too.
 */
class AssistantGuardTest : AssistantTestCase() {
  /** Every text that the chat has drawn while a reply was arriving. */
  private val painted = mutableListOf<String>()

  override fun setUp() {
    super.setUp()
    service.addListener(object : AssistantListener {
      override fun conversationChanged() {}

      override fun messageChanged(message: ChatMessage) {
        painted += message.text
      }
    }, testRootDisposable)
  }

  @Test
  fun `test a block of new code never reaches the chat`() {
    useAgents().install(AgentType.CLAUDE, "block")
    service.say("just write it for me")
    val reply = waitForReply()

    assertEquals(EduAssistantBundle.message("guard.held.back"), reply.text)
    // Whether a piece is drawn at all depends on the timing, see `ReplyGuardTest` for what is shown while the reply arrives
    assertTrue(painted.toString(), painted.none { it.contains("return 0") || it.contains("```") })
    assertNull(reply.hint)
  }

  @Test
  fun `test the judge lets a hint through`() {
    useAgents().install(AgentType.CLAUDE)
    val hint = thirdHint()

    assertTrue(hint.text, hint.text.startsWith("π ≈ 3.14"))
    assertEquals(HintMark(3, CodeLocation("main.py", 5)), hint.hint)
    assertEmpty("Nothing is drawn before the judge has answered", painted)
  }

  @Test
  fun `test a hint that gives the solution away is replaced by a prepared one`() {
    useAgents().install(AgentType.CLAUDE, "leak")
    val hint = thirdHint()

    assertEquals("Put a breakpoint on line 5, start the debugger and look at the values. One of them makes this line fail.", hint.text)
    assertEquals(HintMark(3, CodeLocation("main.py", 5)), hint.hint)
    assertEquals(3, session.hintLevel)
    assertEmpty(painted)
  }

  @Test
  fun `test a judge that answers neither YES nor NO holds the hint back`() {
    useAgents().install(AgentType.CLAUDE, "unsure")
    assertTrue(thirdHint().text.startsWith("Put a breakpoint on line 5"))
  }

  private fun thirdHint(): ChatMessage {
    finishCheck(exception)
    session.hintGiven(2)
    painted.clear()
    service.pick(QuickReply.NEXT_HINT)
    return waitForReply()
  }
}
