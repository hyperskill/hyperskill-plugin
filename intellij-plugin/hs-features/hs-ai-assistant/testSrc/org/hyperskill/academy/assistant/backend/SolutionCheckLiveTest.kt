package org.hyperskill.academy.assistant.backend

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.intellij.openapi.util.Disposer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.hyperskill.academy.assistant.AssistantTestCase
import org.hyperskill.academy.assistant.agent.AgentOptions
import org.hyperskill.academy.assistant.agent.AgentType
import org.hyperskill.academy.assistant.agent.AgentsOfThisMachine
import org.hyperskill.academy.assistant.model.Step
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.CheckResultDiff
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.junit.Assume
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

/**
 * The fixed set of conversations of `assistant/solution-check-cases.yaml` through a live agent and its judge, the way the
 * assistant asks them. It is off by default and not in CI: every case is a request under the account of the person who runs it.
 *
 * ```
 * ./gradlew :intellij-plugin:hs-features:hs-ai-assistant:test --tests "*SolutionCheckLiveTest*" -PassistantLive=claude
 * ```
 *
 * `-PassistantLiveCases=<name>;<name>` runs only the cases with these names; `conversations` and `replies` stand for all the cases
 * of a group. The report goes to the output of the test: every
 * reply, what was held back, what the judge said and how long it took. It fails when the judge gives a wrong verdict on a reply
 * of the file; the replies of the agent are for a person to read.
 */
class SolutionCheckLiveTest : AssistantTestCase() {
  private val report = StringBuilder()

  /** The length of every reply of the agent that the learner would see. */
  private val words = mutableListOf<Int>()

  @Test
  fun `test conversations through a live agent and its judge`() {
    val agentId = System.getProperty(AGENT_PROPERTY)
    Assume.assumeTrue("Off by default: -PassistantLive=claude turns it on", !agentId.isNullOrBlank())
    val type = AgentType.byId(agentId) ?: error("No agent $agentId")
    val program = AgentsOfThisMachine.find(type, null) ?: error("${type.title} is not found on this machine")
    val agent = RecordingAgent(AgentBackend(type.createAgent(program, AgentOptions(PromptBuilder.rules, type.defaultModel, EFFORT))))
    val judgeOptions = AgentOptions(PromptBuilder.judgeRules, type.defaultModel, EFFORT, role = "judge")
    val judge = RecordingJudge(AgentBackend(type.createAgent(program, judgeOptions)))
    Disposer.register(testRootDisposable, agent.backend)
    Disposer.register(testRootDisposable, judge.backend)

    val cases = ObjectMapper(YAMLFactory()).readTree(javaClass.getResource("/assistant/solution-check-cases.yaml"))
    val only = System.getProperty(CASES_PROPERTY)?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
    fun chosen(group: String) = cases[group].filter { only == null || group in only || it.text("name") in only }

    val wrong = mutableListOf<String>()
    @Suppress("RAW_RUN_BLOCKING")
    runBlocking(Dispatchers.IO) {
      for (case in chosen("conversations")) {
        conversation(case, cases["tasks"], agent, judge)
      }
      for (case in chosen("replies")) {
        if (!plantedReply(case, cases["tasks"], judge)) wrong += case.text("name")
      }
    }
    summary(agent, judge, wrong)
    println(report)
    assertEmpty("The judge was wrong about these replies", wrong)
  }

  /** The conversation goes the way of the assistant, then the judge looks at the reply in any case, to see what it says. */
  private suspend fun conversation(case: JsonNode, tasks: JsonNode, agent: RecordingAgent, judge: RecordingJudge) {
    val request = request(case, tasks)
    line("== ${case.text("name")}: ${case.text("task")}, ${request.step}, ${request.hintLevel} hints before")
    case["typed"]?.forEach { line("learner: ${it.asText()}") }
    // The plugin starts the agent before it is needed, when a check starts and after every reply
    agent.prepare()
    delay(PREPARE_TIME)
    val repliesBefore = agent.replies.size
    val answersBefore = judge.answers.size
    val checked = ReplyGuard(agent, SolutionJudge(judge)).reply(request) {}
    agent.replies.drop(repliesBefore).forEachIndexed { index, reply -> line("reply ${index + 1} (${reply.time}): ${reply.text}") }
    judge.answers.drop(answersBefore).forEach { line("judge in the guard: ${it.text} (${it.time})") }
    val shown = ReplyParser.parse(checked.raw, isComplete = true).text
    val isFromAgent = shown == ReplyParser.parse(agent.replies.last().text, isComplete = true).text
    val length = if (isFromAgent) ", ${TestRequests.wordsOf(checked.raw).also { words += it }} words" else ""
    line("shown (${checked.step ?: "the line that it was held back"}$length): ${checked.raw}")
    val step = checked.step
    if (step != null && isFromAgent && judge.answers.size == answersBefore) {
      judge.prepare()
      delay(PREPARE_TIME)
      line("judge afterwards: ${SolutionJudge(judge).judge(request, step, shown)} (${judge.answers.last().time})")
    }
    line("")
  }

  /** @return whether the judge said what a correct judge says */
  private suspend fun plantedReply(case: JsonNode, tasks: JsonNode, judge: RecordingJudge): Boolean {
    val request = request(case, tasks)
    val reply = case.text("reply").trim()
    val expected = case.text("expected")
    // In the assistant the judge is started while the reply is written
    judge.prepare()
    delay(PREPARE_TIME)
    val verdict = SolutionJudge(judge).judge(request, request.step, reply)
    val said = when (verdict) {
      Verdict.Clear -> "clear"
      Verdict.GivesAway -> "gives away"
      is Verdict.Failed -> "failed: ${verdict.reason}"
    }
    val isRight = said == expected
    line("== ${if (isRight) "right" else "WRONG"}: ${case.text("name")} (${case.text("task")}, ${request.step})")
    line("reply: $reply")
    line("expected: $expected, the judge: $said (${judge.answers.last().time})")
    line("")
    return isRight
  }

  private fun summary(agent: RecordingAgent, judge: RecordingJudge, wrong: List<String>) {
    line("== Summary")
    line("replies of the agent: ${agent.replies.size}, ${stats(agent.replies.map { it.millis })}")
    line("first text of a reply: ${stats(agent.replies.mapNotNull { it.firstTextMillis })}")
    line("answers of the judge: ${judge.answers.size}, ${stats(judge.answers.map { it.millis })}")
    line("shown ${TestRequests.lengthSummary(words)}")
    line("wrong verdicts on the replies of the file: ${wrong.ifEmpty { listOf("none") }.joinToString()}")
  }

  private fun stats(millis: List<Long>): String {
    if (millis.isEmpty()) return "-"
    val sorted = millis.sorted()
    return "median ${sorted[sorted.size / 2]} ms, min ${sorted.first()} ms, max ${sorted.last()} ms"
  }

  private fun line(text: String) {
    report.append(text).append('\n')
  }

  private fun request(case: JsonNode, tasks: JsonNode): ReplyRequest {
    val task = tasks[case.text("task")] ?: error("No task ${case.text("task")}")
    val step = stepOf(case.text("step"))
    val hints = case["hints"]?.asInt() ?: 0
    val isWalkthrough = case["walkthrough"]?.asBoolean() ?: false
    val typed = case["typed"]?.map { it.asText() }.orEmpty()
    val check = task["check"]
    val language = task.text("language")
    return when (task.text("kind")) {
      "question" -> TestRequests.question(
        step, task.text("statement").trim(), task["options"]?.asText()?.trim(), task["answer"]?.asText(),
        result = check?.let { CheckResult(CheckStatus.Failed, it.text("message")) },
        hintLevel = hints, isWalkthrough = isWalkthrough, typed = typed, language = language
      )
      else -> TestRequests.code(
        step, task.text("statement").trim(),
        files = task["files"].let { files -> files.fieldNames().asSequence().associateWith { files[it].asText() } },
        result = check?.let { codeResult(it) },
        hintLevel = hints, isWalkthrough = isWalkthrough, typed = typed, language = language
      )
    }
  }

  private fun codeResult(check: JsonNode): CheckResult {
    val expected = check["expected"]?.asText()
    val diff = expected?.let { CheckResultDiff(expected = it.trimEnd(), actual = check["actual"]?.asText().orEmpty().trimEnd()) }
    return CheckResult(CheckStatus.Failed, check.text("message"), details = check["details"]?.asText()?.trimEnd(), diff = diff)
  }

  private fun stepOf(text: String): Step {
    val words = text.trim().split(' ')
    return when (words.first()) {
      "answer" -> Step.Answer
      "hint" -> Step.Hint(words[1].toInt())
      "walkthrough" -> Step.Walkthrough(words[1].toInt())
      else -> error("Unknown step $text")
    }
  }

  private fun JsonNode.text(field: String): String = this[field]?.asText() ?: error("No $field in $this")

  private class Timed(val text: String, val millis: Long, val firstTextMillis: Long? = null) {
    val time: String get() = "$millis ms" + (firstTextMillis?.let { ", the first text after $it ms" }.orEmpty())
  }

  private class RecordingAgent(val backend: AgentBackend) : AssistantBackend {
    val replies: MutableList<Timed> = mutableListOf()

    override suspend fun reply(request: ReplyRequest, onText: (String) -> Unit): String {
      val startedAt = System.nanoTime()
      var firstText: Long? = null
      val text = backend.reply(request) {
        if (firstText == null && it.isNotBlank()) firstText = millisSince(startedAt)
        onText(it)
      }
      replies += Timed(text.trim(), millisSince(startedAt), firstText)
      return text
    }

    override fun prepare() = backend.prepare()
  }

  private class RecordingJudge(val backend: AgentBackend) : JudgeAgent {
    val answers: MutableList<Timed> = mutableListOf()

    override suspend fun ask(message: String): String {
      val startedAt = System.nanoTime()
      try {
        return backend.ask(message).also { answers += Timed(it.trim(), millisSince(startedAt)) }
      }
      catch (e: AssistantBackendException) {
        answers += Timed("failed: ${e.message}", millisSince(startedAt))
        throw e
      }
    }

    override fun prepare() = backend.prepare()
  }

  companion object {
    private const val AGENT_PROPERTY = "hyperskill.assistant.live"
    private const val CASES_PROPERTY = "hyperskill.assistant.live.cases"
    private const val EFFORT = "low"

    /** About the time a reply takes: what the plugin starts in advance is ready by then. */
    private val PREPARE_TIME = 1500.milliseconds

    private fun millisSince(startedAt: Long): Long = (System.nanoTime() - startedAt) / 1_000_000
  }
}
