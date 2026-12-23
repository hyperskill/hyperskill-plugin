package org.hyperskill.academy.assistant.model

import org.hyperskill.academy.assistant.context.CheckSnapshot
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.tasks.Task

/**
 * Everything the assistant remembers about one task: the conversation, the hints given, the last check.
 * It lives as long as the project is open. Read and changed on the EDT only.
 */
internal class AssistantSession(var task: Task) {
  private val _messages: MutableList<ChatMessage> = mutableListOf()
  val messages: List<ChatMessage> get() = _messages

  val kind: TaskKind get() = TaskKind.of(task)

  /** Whether the task is a stage of a project, and not a step of a topic. */
  val isStage: Boolean get() = (task.course as? HyperskillCourse)?.isTaskInProject(task) == true

  var lastCheck: CheckSnapshot? = null
    private set

  /** The last step of the ladder that the learner got for the current problem, 0 before the first hint. */
  var hintLevel: Int = 0
    private set

  /** 0 until the learner agrees to a walkthrough, then the number of the step they are on. */
  var walkthroughStep: Int = 0
    private set

  val isWalkthrough: Boolean get() = walkthroughStep > 0

  /** A task that was solved before the project was opened has no check here. */
  val isSolved: Boolean get() = lastCheck?.isSolved ?: (task.status == CheckStatus.Solved)
  val isFailed: Boolean get() = lastCheck?.isFailed == true

  /** The fact that is shown to the learner next to the name of the stage. */
  val isSolvedWithHelp: Boolean get() = isSolved && isWalkthrough

  val areHintsOver: Boolean get() = hintLevel >= HintLadder.LAST_LEVEL

  /** Whether the last message is a question of the assistant that the learner can answer or skip. */
  val isQuestionOpen: Boolean
    get() {
      val last = messages.lastOrNull { it.author != Author.PLUGIN } ?: return false
      return last.author == Author.ASSISTANT && QuickReply.SKIP_QUESTION in last.replies
    }

  fun add(message: ChatMessage): ChatMessage {
    _messages += message
    return message
  }

  fun remove(message: ChatMessage) {
    _messages -= message
  }

  fun checkFinished(check: CheckSnapshot) {
    val previous = lastCheck
    // A new problem starts the ladder from the beginning; the same one goes on from where the learner stopped.
    // Another wrong answer to the same question is not a new problem
    if (kind == TaskKind.CODE && previous != null && check.isFailed && !check.isSameProblem(previous)) {
      hintLevel = 0
    }
    lastCheck = check
  }

  fun hintGiven(level: Int) {
    hintLevel = maxOf(hintLevel, level)
  }

  fun nextWalkthroughStep(): Int = ++walkthroughStep

  /**
   * What the learner can ask for at any moment; the answers to a question of the assistant are kept in its message.
   *
   * @param canGoOn whether something comes after this task
   */
  fun suggestions(canGoOn: Boolean): List<QuickReply> {
    val next = listOfNotNull((if (isStage) QuickReply.NEXT_STAGE else QuickReply.NEXT_TASK).takeIf { canGoOn })
    return when (kind) {
      TaskKind.THEORY -> listOf(QuickReply.THEORY_IS_UNCLEAR, QuickReply.SHOW_EXAMPLE, QuickReply.CHECK_ME) + next
      TaskKind.QUESTION -> when {
        isSolved -> next
        isWalkthrough -> listOf(QuickReply.NEXT_STEP)
        isFailed || hintLevel > 0 -> listOfNotNull(hintReply(), QuickReply.QUESTION_IS_UNCLEAR.takeIf { hintLevel == 0 || !isFailed })
        else -> listOf(QuickReply.QUESTION_IS_UNCLEAR, hintReply())
      }
      TaskKind.CODE -> when {
        isSolved -> next
        isWalkthrough -> listOfNotNull(QuickReply.NEXT_STEP, QuickReply.EXPLAIN_ERROR.takeIf { isFailed })
        isFailed -> listOfNotNull(hintReply(), QuickReply.EXPLAIN_ERROR, QuickReply.TASK_IS_UNCLEAR.takeIf { hintLevel == 0 })
        hintLevel > 0 -> listOf(hintReply(), QuickReply.TASK_IS_UNCLEAR)
        else -> listOf(QuickReply.TASK_IS_UNCLEAR, QuickReply.WHERE_TO_START, QuickReply.CODE_DOES_NOT_WORK)
      }
    }
  }

  fun hintReply(): QuickReply = when {
    areHintsOver -> QuickReply.WALK_ME_THROUGH
    hintLevel > 0 -> QuickReply.NEXT_HINT
    else -> QuickReply.HINT
  }
}
