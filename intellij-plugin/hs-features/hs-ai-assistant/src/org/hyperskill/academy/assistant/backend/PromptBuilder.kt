package org.hyperskill.academy.assistant.backend

import org.hyperskill.academy.assistant.context.CheckSnapshot
import org.hyperskill.academy.assistant.context.FailureKind
import org.hyperskill.academy.assistant.context.TaskContext
import org.hyperskill.academy.assistant.model.HintLadder
import org.hyperskill.academy.assistant.model.Step

/**
 * Writes a request to a model: the rules of the behaviour as the system prompt, everything about the task
 * and the instruction for the current step as the message. The rules are in `resources/assistant/rules.md`.
 */
internal object PromptBuilder {
  private const val MAX_STATEMENT = 12_000
  private const val MAX_FILE = 16_000
  private const val MAX_FILES = 48_000
  private const val MAX_OUTPUT = 4_000
  private const val MAX_TURNS = 16

  val rules: String by lazy {
    val stream = PromptBuilder::class.java.getResourceAsStream("/assistant/rules.md") ?: error("Cannot find the rules of the assistant")
    stream.bufferedReader().use { it.readText() }.replace("\r\n", "\n")
  }

  fun message(request: ReplyRequest): String = listOfNotNull(
    section("The program", program(request.task)),
    section("The task statement", cut(request.task.statement, MAX_STATEMENT)),
    section("The learner's files", files(request.task)),
    request.check?.let { section("The last check", check(it, request)) },
    section("The conversation so far", conversation(request)),
    section("What to write now", instruction(request))
  ).joinToString("\n\n")

  private fun section(title: String, text: String): String = "# $title\n\n$text"

  private fun program(task: TaskContext): String = buildString {
    append("Project or course: ").append(task.program).append(" (").append(task.language).append(")\n")
    append("The learner is here: ").append(task.place.position).append(" \u00B7 ").append(task.place.title)
    if (task.stages.isNotEmpty()) {
      append("\nAll stages:")
      task.stages.forEachIndexed { index, stage ->
        val state = when (stage.state) {
          TaskContext.State.SOLVED -> "solved"
          TaskContext.State.CURRENT -> "current"
          TaskContext.State.AHEAD -> "not reached yet"
        }
        append("\n").append(index + 1).append(". ").append(stage.title).append(" - ").append(state)
      }
    }
    if (task.topics.isNotEmpty()) {
      append("\nTopics this stage relies on: ").append(task.topics.joinToString(", "))
    }
  }

  private fun files(task: TaskContext): String {
    if (task.files.isEmpty()) return "There are no files yet."
    var left = MAX_FILES
    return task.files.entries.sortedByDescending { it.key == task.openFile }.joinToString("\n\n") { (name, text) ->
      val shown = cut(text, minOf(MAX_FILE, left))
      left = maxOf(0, left - shown.length)
      val mark = if (name == task.openFile) " (open in the editor)" else ""
      "## $name$mark\n\n```\n${numbered(shown)}\n```"
    }
  }

  private fun numbered(text: String): String {
    val lines = text.trimEnd().lines()
    val width = lines.size.toString().length
    return lines.withIndex().joinToString("\n") { (index, line) -> "${(index + 1).toString().padStart(width)}| $line".trimEnd() }
  }

  private fun check(check: CheckSnapshot, request: ReplyRequest): String = buildString {
    val result = when (check.failure) {
      null -> "Passed: the task is solved."
      FailureKind.COMPILATION -> "Failed: the code does not compile, or it has a syntax error."
      FailureKind.EXCEPTION -> "Failed: the program stopped with an error."
      FailureKind.WRONG_ANSWER -> "Failed: the program works, but it gives a wrong result."
      FailureKind.TIMEOUT -> "Failed: the program ran for too long."
      FailureKind.ENVIRONMENT -> "The check could not run. The learner's code was not judged."
    }
    append(result)
    if (request.haveFilesChangedSinceCheck) append(" The learner has changed the code since then.")
    if (check.failure == null) return@buildString
    if (check.message.isNotBlank()) append("\n\nMessage:\n```\n").append(cut(check.message, MAX_OUTPUT)).append("\n```")
    if (check.expected != null && check.actual != null) {
      append("\n\nExpected:\n```\n").append(cut(check.expected, MAX_OUTPUT)).append("\n```")
      append("\n\nActual:\n```\n").append(cut(check.actual, MAX_OUTPUT)).append("\n```")
    }
    if (check.details.isNotBlank() && check.details != check.message) {
      append("\n\nDetails:\n```\n").append(cut(check.details, MAX_OUTPUT)).append("\n```")
    }
    check.errorLocation?.let { append("\n\nThe error points at `").append(it.file).append(":").append(it.line).append("`.") }
  }

  private fun conversation(request: ReplyRequest): String {
    val turns = request.conversation.filter { it.text.isNotBlank() }.takeLast(MAX_TURNS)
    if (turns.isEmpty()) return "Nothing has been said yet."
    return turns.joinToString("\n\n") { turn ->
      val author = when {
        turn.isLearner && turn.pressed != null -> "The learner pressed the button"
        turn.isLearner -> "The learner typed"
        turn.hintLevel != null -> "You (hint ${turn.hintLevel})"
        else -> "You"
      }
      "$author: ${turn.text}"
    }
  }

  private fun instruction(request: ReplyRequest): String = when (val step = request.step) {
    is Step.ExplainFailure -> explainFailure(request)
    is Step.ExplainError -> "The learner asks what the message of the last check means. Explain it in plain words and say how to read " +
                            "such a message next time. This is not a hint: don't say how to fix the code." + lineRule(request, step)
    is Step.ExplainTask -> "The learner does not understand the task. Say in other words what the program has to do, and show one " +
                           "example of what goes in and what comes out. A block with this example is allowed, a block with code is not. " +
                           "Talk about the task only: say nothing about the learner's code and ask no question."
    is Step.Hint -> hint(request, step)
    is Step.Answer -> answer(request)
    is Step.AskAboutSolution -> "The check has passed, so the task is solved. Say so in two or three words and ask one question that " +
                                "shows whether the learner understands their own code: what it prints for a certain input or after a " +
                                "small change, why a certain line is needed, or what happens in an unusual case. They must be able to " +
                                "answer in one sentence after reading the code, but a person who only copied it would have to think. " +
                                "Don't ask about a change that would not compile. Name the function, the variable or the value you ask " +
                                "about. Don't give the answer and don't talk about the next stage."
    is Step.Walkthrough -> "The hints are over, and the learner agreed to go through the solution with you. This is message " +
                           "${step.number} of the walkthrough. Look at the current code and name one thing, the next one to write: what " +
                           "it has to do and why, in words, without code. Don't say what comes after it: that is the next message. If " +
                           "the learner did the previous thing in a wrong way, say in words what to correct instead. If nothing is left " +
                           "to write, ask them to run the check." + lineRule(request, step)
  }

  private fun explainFailure(request: ReplyRequest): String = when (request.check?.failure) {
    FailureKind.ENVIRONMENT ->
      "The check could not run. It is not the learner's fault and not the point of the task, so say directly what to do, starting with " +
      "the most likely reason."
    FailureKind.COMPILATION ->
      "The check has just failed, because the code does not compile or has a syntax error. This is not the point of the task, so explain " +
      "it directly: what the message means, which line it points at, and what to look for in such a message next time. Don't write the " +
      "corrected line." + lineRule(request, Step.ExplainFailure)
    else ->
      "The check has just failed. Say in plain words what happened: what the test did, what it expected and what came out, or which " +
      "error stopped the program. This is not a hint yet: say nothing about the reason, about what is wrong in the code or where to " +
      "look, and don't name the line, even if the error does." +
      (if (request.isWalkthrough) "" else " Then ask whether the learner wants a hint.")
  }

  private fun hint(request: ReplyRequest, step: Step.Hint): String = "${hintDescription(step.level)}${lineRule(request, step)}"

  private fun hintDescription(level: Int): String = "Give hint $level of ${HintLadder.LAST_LEVEL}. " + when (level) {
    1 -> "It is a leading question that makes the learner look at the right thing. Don't explain the reason and don't say what to change."
    2 -> "It is the idea in words: the concept or the approach that is missing here. If one of the topics of this stage covers it, name " +
         "the topic. Don't say what to change in the code."
    3 -> "It is the exact place and the reason: which line or condition it is, and why it gives this result. Stop at the reason. Don't " +
         "say what to write, save, add or use instead and don't give a plan, not even in words: working that out is what is left for the " +
         "learner. Only if the learner has written nothing for this part yet, there is no place to show: then give the plan of the " +
         "solution step by step, in words."
    else -> "It is a similar example: a few short lines of code, six at most, that solve a different small problem with the same idea, " +
            "and one sentence about the idea they share. A block of code is allowed here. The learner has to carry the idea over and not " +
            "copy a line, so take a problem with another type of value or another action than in their task: no line of the example may " +
            "do the job if it is pasted into their program. Don't say how to use the idea in their code."
  }

  private fun answer(request: ReplyRequest): String = buildString {
    append("Answer the learner's last message.")
    val check = request.check
    when {
      check?.isSolved == true ->
        append(" The task is solved. If they answered your question about their code, say whether the answer is right and explain it in ")
          .append("one or two sentences. Don't ask another question.")
      request.isWalkthrough ->
        append(" You are going through the solution together, one thing at a time. If they ask what to write, say in words, without code, ")
          .append("how to do the one thing your last message was about. Say nothing about the lines after it: they come when this one is ")
          .append("written.")
      request.hintLevel < HintLadder.LAST_LEVEL -> {
        val next = Step.Hint(request.hintLevel + 1)
        append(" If they tell you their plan, react to the plan: what in it will work, and one thing to think about.")
        append(" If they ask what something means or how it works, explain that and stop there: a question is not a request for a hint.")
        append(" If they ask for the code or the answer, decline in one sentence and ask whether they want the next hint. ")
          .append("Don't give it yet.")
        append(" If they are lost or upset, say in one sentence what the program has to do and ask whether they want the next hint. Don't ")
          .append("say what is wrong in the code.")
        append(" Only if they accept your offer of a hint or ask for a hint, reply with the next hint and put the command `@hint` first. ")
          .append("This is what the hint has to be. ").append(hint(request, next))
      }
      else ->
        append(" All the hints have been given. If they ask for one more or are still stuck, offer to go through the solution together, ")
          .append("step by step, and say that the task will be marked as solved with help.")
    }
  }

  private fun lineRule(request: ReplyRequest, step: Step): String = when {
    request.mayShowLine(step) ->
      "\n\nIf the message is about one line of the learner's code, put the command `@line <file>:<number>` first."
    step is Step.Hint -> "\n\nDon't name the line and don't use `@line`: at this point finding the place is a part of the task."
    else -> ""
  }

  private fun cut(text: String, limit: Int): String =
    if (text.length <= limit) text else text.take(limit).substringBeforeLast('\n') + "\n[the rest is left out]"
}
