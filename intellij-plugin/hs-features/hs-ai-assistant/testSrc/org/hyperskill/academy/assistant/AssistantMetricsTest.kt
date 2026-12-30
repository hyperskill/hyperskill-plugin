package org.hyperskill.academy.assistant

import org.hyperskill.academy.assistant.agent.AgentType
import org.hyperskill.academy.assistant.model.HintLadder
import org.hyperskill.academy.assistant.model.QuickReply
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillFrontendEvent
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillFrontendEventType
import org.hyperskill.academy.learning.stepik.hyperskill.metrics.HyperskillMetricsService
import org.hyperskill.academy.learning.stepik.hyperskill.metrics.HyperskillMetricsService.Companion.getRoute
import org.junit.Test

/**
 * The events of the assistant for the statistics of Hyperskill, see [AssistantMetrics]. Without agents the replies are prepared ones.
 */
class AssistantMetricsTest : AssistantTestCase() {
  private val events: List<HyperskillFrontendEvent>
    get() = HyperskillMetricsService.getInstance().allFrontendEvents(emptyQueue = false)
      .filter { it.action == HyperskillFrontendEventType.ASSISTANT }

  /** The target and the kind of the reply, the number of the hint and the reason, as one line for each event. */
  private val described: List<String>
    get() = events.map { event ->
      listOfNotNull(event.target, event.context.reply, event.context.hintLevel?.toString(), event.context.reason).joinToString(" ")
    }

  @Test
  fun `test the hints and the walkthrough are recorded on the page of the stage`() {
    finishCheck(wrongAnswer)
    repeat(HintLadder.LAST_LEVEL) {
      service.pick(session.hintReply())
      waitForReply()
    }
    service.pick(QuickReply.WALK_ME_THROUGH)
    service.pick(QuickReply.AGREE_TO_WALKTHROUGH)
    waitForReply()
    service.pick(QuickReply.NEXT_STEP)
    waitForReply()
    finishCheck(CheckResult.SOLVED)

    assertEquals(
      listOf(
        "reply explain_failure", "reply hint 1", "reply hint 2", "reply hint 3", "reply hint 4",
        "walkthrough_started", "reply walkthrough", "reply walkthrough", "solved_with_help", "reply question"
      ),
      described
    )
    assertEquals(listOf(stage.getRoute()), events.map { it.route }.distinct())
    val replies = events.filter { it.target == AssistantEvent.REPLY.code }
    assertEquals(listOf(AssistantMetrics.PREPARED), replies.map { it.context.agent }.distinct())
    assertTrue("Every reply has its time", replies.all { (it.context.durationMs ?: -1) >= 0 })
  }

  @Test
  fun `test going on from the assistant is recorded as Next with its place`() {
    finishCheck(CheckResult.SOLVED)
    service.pick(QuickReply.NEXT_STAGE)

    val event = HyperskillMetricsService.getInstance().allFrontendEvents(emptyQueue = false)
      .single { it.action == HyperskillFrontendEventType.NEXT }
    assertEquals(stage.getRoute(), event.route)
    assertEquals("solved", event.target)
    assertEquals(HyperskillMetricsService.ASSISTANT_SOURCE, event.context.source)
  }

  @Test
  fun `test an answer to the question after a solved task is told from a skipped one`() {
    finishCheck(CheckResult.SOLVED)
    service.say("it returns 0 for an empty list")
    waitForReply()
    service.say("and why is it a float?")
    waitForReply()

    assertEquals(
      listOf("reply question", "message", "question_answered", "reply answer", "message", "reply answer"),
      described
    )
  }

  @Test
  fun `test a skipped question is recorded`() {
    finishCheck(CheckResult.SOLVED)
    service.pick(QuickReply.SKIP_QUESTION)

    assertEquals(listOf("reply question", "question_skipped"), described)
  }

  @Test
  fun `test the window shown by the plugin is told from one opened by the learner`() {
    service.showingByPlugin()
    service.windowShown()
    service.windowShown()

    assertEquals(listOf("opened", "opened"), described)
    assertEquals(listOf(AssistantMetrics.FIRST_START, null), events.map { it.context.source })
    assertEquals(listOf(stage.getRoute()), events.map { it.route }.distinct())
  }

  @Test
  fun `test a hint held back by the judge is recorded with the reason`() {
    useAgent(AgentType.CLAUDE, "leak")
    finishCheck(exception)
    session.hintGiven(2)
    service.pick(QuickReply.NEXT_HINT)
    waitForReply()

    assertEquals(
      listOf("reply explain_failure", "held_back hint 3 gives_away", "held_back hint 3 gives_away", "reply hint 3 held_back"),
      described
    )
    assertEquals(listOf(AgentType.CLAUDE.id), events.map { it.context.agent }.distinct())
  }

  @Test
  fun `test a block of code in a reply is recorded`() {
    useAgent(AgentType.CLAUDE, "block")
    service.say("just write it for me")
    waitForReply()

    assertEquals(listOf("message", "held_back answer code_block", "held_back answer code_block", "reply answer held_back"), described)
  }

  @Test
  fun `test a failure of the agent is recorded, and the prepared reply that came instead`() {
    useAgent(AgentType.CODEX, "error")
    service.say("a question")
    waitForReply()

    assertEquals(listOf("message", "failed prepared_instead", "reply answer"), described)
    assertEquals(listOf(null, AgentType.CODEX.id, AssistantMetrics.PREPARED), events.map { it.context.agent })
  }

  @Test
  fun `test no event has the text of a message or of a reply`() {
    finishCheck(CheckResult.SOLVED)
    service.say("my secret answer")
    waitForReply()

    val mapper = HyperskillConnector.getInstance().objectMapper
    for (event in events) {
      val json = mapper.writeValueAsString(event)
      assertFalse(json, json.contains("secret"))
      assertFalse(json, json.contains("average"))
    }
  }
}
