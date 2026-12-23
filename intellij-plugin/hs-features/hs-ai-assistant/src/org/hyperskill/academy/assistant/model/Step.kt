package org.hyperskill.academy.assistant.model

/**
 * What the assistant has to say next. The plugin decides this, not the model: the model only writes the text of the step,
 * so it can neither skip a hint nor start a walkthrough by itself.
 */
internal sealed class Step {
  /** The check has failed, or it could not run: say what happened. */
  data object ExplainFailure : Step()

  /** One step of the hint ladder, see [HintLadder]. */
  data class Hint(val level: Int) : Step()

  /** Tell the task, the question or the theory in other words. */
  data object ExplainTask : Step()

  /** Show one more example of what the theory tells. */
  data object ShowExample : Step()

  /** Tell what the message of the last check means. */
  data object ExplainError : Step()

  /** Answer what the learner has typed. */
  data object Answer : Step()

  /**
   * One question that shows whether the learner understands: their own code or their answer when the task is solved,
   * or the theory when they ask to check them.
   */
  data object AskQuestion : Step()

  /** The hints are over, and the learner agreed to go through the solution: the next thing to write or to think of, in words. */
  data class Walkthrough(val number: Int) : Step()
}

internal object HintLadder {
  const val LAST_LEVEL = 4

  /**
   * From this level on a hint names the place in the code. Before it, finding the place is a part of the task,
   * unless the error itself points at a line.
   */
  const val PLACE_LEVEL = 3
}
