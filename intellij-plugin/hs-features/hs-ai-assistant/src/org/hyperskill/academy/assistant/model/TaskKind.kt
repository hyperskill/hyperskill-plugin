package org.hyperskill.academy.assistant.model

import org.hyperskill.academy.learning.courseFormat.tasks.QuizTask
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.courseFormat.tasks.TheoryTask
import org.hyperskill.academy.learning.courseFormat.tasks.UnsupportedTask

/**
 * What the learner does on a step. It decides what the assistant talks about and what the learner can ask for.
 */
internal enum class TaskKind {
  /** Writes a program, a query or a page in the editor. */
  CODE,

  /** Gives an answer: chooses an option, puts items in order, types a number or a text. */
  QUESTION,

  /** Reads: there is nothing to solve and nothing to check. */
  THEORY;

  companion object {
    fun of(task: Task): TaskKind = when (task) {
      is TheoryTask -> THEORY
      is UnsupportedTask -> QUESTION
      is QuizTask -> if (task.blockName in QuizTask.ANSWER_FILES) CODE else QUESTION
      else -> CODE
    }
  }
}
