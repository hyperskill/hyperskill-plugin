package org.hyperskill.academy.assistant.backend

import org.hyperskill.academy.assistant.context.FailureKind
import org.hyperskill.academy.assistant.model.HintLadder
import org.hyperskill.academy.assistant.model.Step
import org.hyperskill.academy.assistant.model.TaskKind

/**
 * What the model has to write now. The plugin has decided it already, see [Step]; here it is told in words.
 *
 * The three kinds of tasks have their own words, because there are different things to hold back: the code, the right answer,
 * and nothing at all in theory.
 */
internal object StepInstructions {
  fun of(request: ReplyRequest): String = when (request.task.kind) {
    TaskKind.CODE -> code(request)
    TaskKind.QUESTION -> question(request)
    TaskKind.THEORY -> theory(request.step)
  }

  private fun code(request: ReplyRequest): String = when (val step = request.step) {
    is Step.ExplainFailure -> explainFailure(request)
    is Step.ExplainError -> "The learner asks what the message of the last check means. Explain it in plain words and say how to read " +
                            "such a message next time. This is not a hint: don't say how to fix the code." + lineRule(request, step)
    is Step.ExplainTask -> "The learner does not understand the task. Say in other words what the program has to do, and show one " +
                           "example of what goes in and what comes out. If the statement has one, copy it exactly: only such a copy " +
                           "may be a block. Otherwise write the values in a sentence. A block with code is not allowed. Talk about the " +
                           "task only: say nothing about the learner's code and ask no question."
    is Step.ShowExample -> SHOW_EXAMPLE
    is Step.Hint -> hint(request, step)
    is Step.Answer -> answer(request)
    is Step.AskQuestion -> "The check has passed, so the task is solved. Say so in two or three words and ask one question that " +
                           "shows whether the learner understands their own code: what it prints for a certain input or after a " +
                           "small change, why a certain line is needed, what happens in an unusual case, or what is wrong in a claim " +
                           "about their code that sounds right, for example that a certain line could be left out or replaced. They " +
                           "must be able to answer in one sentence after reading the code, but a person who only copied it would have " +
                           "to think. Don't ask about a change that would not compile. Name the function, the variable or the value " +
                           "you ask about. Don't give the answer and don't talk about the next stage."
    is Step.Walkthrough -> "The hints are over, and the learner agreed to go through the solution with you. This is message " +
                           "${step.number} of the walkthrough. Look at the current code and name one thing, the next one to write: what " +
                           "it has to do and why, in words, without code. Don't say what comes after it: that is the next message. If " +
                           "the learner did the previous thing in a wrong way, say in words what to correct instead. If nothing is left " +
                           "to write, ask them to run the check." + lineRule(request, step)
  }

  private fun explainFailure(request: ReplyRequest): String = when (request.check?.failure) {
    FailureKind.ENVIRONMENT -> COULD_NOT_RUN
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

  private fun hint(request: ReplyRequest, step: Step.Hint): String = "${hintDescription(request, step.level)}${lineRule(request, step)}"

  private fun hintDescription(request: ReplyRequest, level: Int): String = hintNumber(level) + when (level) {
    1 -> "It is a leading question that makes the learner look at the right thing. Don't explain the reason and don't say what to change."
    2 -> "It is the idea in words: the concept or the approach that is missing here. Start from the kind of problem it solves, in " +
         "general and not in their code, then give the idea as the answer to it. ${whereItIsCovered(request)} Don't say what to " +
         "change in the code. Three short sentences, 50 words at most."
    3 -> "It is the exact place and the reason: which line or condition it is, and why it gives this result. Stop at the reason. Don't " +
         "say what to write, save, add or use instead and don't give a plan, not even in words: working that out is what is left for the " +
         "learner. Only if the learner has written nothing for this part yet, there is no place to show: then give the plan of the " +
         "solution step by step, in words."
    else -> "It is a similar example: a few short lines of code, six at most, that solve a different small problem with the same idea, " +
            "and one sentence about the idea they share. A block of code is allowed here. The learner has to carry the idea over and not " +
            "copy a line, so take a problem with another type of value or another action than in their task: no line of the example may " +
            "do the job if it is pasted into their program. Don't say how to use the idea in their code. $NO_EXAMPLE_FOR_A_TINY_TASK"
  }

  private fun answer(request: ReplyRequest): String = buildString {
    append("Answer the learner's last message.")
    when {
      request.isSolved ->
        append(" The task is solved. If they answered your question about their code, $VERDICT_IS_LAST Don't ask another question.")
      request.isWalkthrough ->
        append(" You are going through the solution together, one thing at a time. If they ask what to write, say in words, without code, ")
          .append("how to do the one thing your last message was about. Say nothing about the lines after it: they come when this one is ")
          .append("written.")
      request.hintLevel < HintLadder.LAST_LEVEL -> {
        append(" If they tell you their plan, react to the plan: what in it will work, and one thing to think about.")
        append(" If your last hint was a question and they answer it: when the answer is right, say so in a few words and ask what ")
          .append("follows from it for their code; when it is wrong or right only in part, ask one narrower question about the same ")
          .append("thing, for example with a value from the test. Don't name or quote the line and don't say the reason: that is a ")
          .append("later hint.")
        append(" If they ask what something means or how it works, explain that and stop there: a question is not a request for a hint.")
        append(" If they ask for the code or the answer, decline in one sentence and ask whether they want the next hint. ")
          .append("Don't give it yet.")
        append(" If they are lost or upset, say in one sentence what the program has to do and ask whether they want the next hint. Don't ")
          .append("say what is wrong in the code.")
        append(nextHintRule(hint(request, Step.Hint(request.hintLevel + 1))))
      }
      else -> append(HINTS_ARE_OVER)
    }
  }

  private fun lineRule(request: ReplyRequest, step: Step): String = when {
    request.mayShowLine(step) ->
      "\n\nIf the message is about one line of the learner's code, put the command `@line <file>:<number>` first."
    step is Step.Hint -> "\n\nDon't name the line and don't use `@line`: at this point finding the place is a part of the task."
    else -> ""
  }

  private fun question(request: ReplyRequest): String = when (val step = request.step) {
    is Step.ExplainFailure, is Step.ExplainError -> questionFailure(request)
    is Step.ExplainTask -> "The learner does not understand the question. Say in other words what it asks and what an answer to it has " +
                           "to be: one option, several, an order, a number, a word. Explain a term from it if it may be new to them. " +
                           "This is not a hint: don't say how to find the answer and say nothing about any of the options."
    is Step.ShowExample -> SHOW_EXAMPLE
    is Step.Hint -> questionHint(request, step.level)
    is Step.Answer -> answerOnQuestion(request)
    is Step.AskQuestion -> "The check has passed: the learner's answer is right. Say so in two or three words and ask one question that " +
                           "shows whether they know why it is right: the reason for it, why another option doesn't fit, what the " +
                           "answer would be after a small change, or what is wrong in a claim about it that sounds right. They must " +
                           "be able to answer in one sentence, but a person who has guessed would have to think. Don't give the " +
                           "answer to your question and don't talk about the next task."
    is Step.Walkthrough -> "The hints are over, and the learner agreed to reason the question out with you. This is message " +
                           "${step.number} of it. Make one step of the reasoning, the next one: what to look at and what follows from " +
                           "it. Don't say what comes after it: that is the next message. The last step, the answer itself, is always the " +
                           "learner's: never name it. When nothing else is left, ask them to give the answer and run the check."
  }

  private fun questionFailure(request: ReplyRequest): String = when (request.check?.failure) {
    FailureKind.ENVIRONMENT -> "$COULD_NOT_RUN Say nothing about the question itself: this is not a hint."
    else ->
      "The check has just failed: the learner's answer is wrong. Say so in one short sentence. If the check has left a comment, say in " +
      "plain words what it means. This is not a hint yet: don't say what is wrong in the answer and say nothing about the options that " +
      "the learner didn't choose." + (if (request.isWalkthrough) "" else " Then ask whether the learner wants a hint.")
  }

  private fun questionHint(request: ReplyRequest, level: Int): String = hintNumber(level) + when (level) {
    1 -> "It is a leading question that makes the learner look at the right thing: a word in the question, or a small case to try. " +
         "Don't explain anything. Don't name any of the options and don't say which of them to look at, even if it is the one that the " +
         "learner chose."
    2 -> "It is the idea in words: the rule or the concept that the question is about. Start from the kind of problem it solves, then " +
         "give the rule as the answer to it. ${whereItIsCovered(request)} Say it in general, " +
         "as if there was no question: take no value, no name and no option from it. Applying the idea is what is left for the learner. " +
         "Three short sentences, 50 words at most."
    3 -> "It is the reason: take the answer that the check has rejected and say why it doesn't fit. Talk about that answer only and stop " +
         "before the right one: don't say what has to be there instead, not even as a result, and say nothing about the other options. " +
         "If no answer has been rejected yet, say how the learner can test an answer by themselves: which case to try or what to compare."
    else -> "It is a similar example: one small question of your own, with one answer, with the same idea and other values. If they are " +
            "numbers, take ones that are several times bigger than in the question, but still easy to count in the head: then the " +
            "answer is not one of the options. Show how the answer comes out, one step after another, and name it at the end. A block " +
            "of code is allowed here, four lines at most. The learner has to carry the idea over: don't say how to use it in their " +
            "question."
  }

  private fun answerOnQuestion(request: ReplyRequest): String = buildString {
    append("Answer the learner's last message.")
    when {
      request.isSolved ->
        append(" The answer has been found, so you can talk about it openly. If they answered your question, $VERDICT_IS_LAST ")
          .append("Don't ask another question.")
      request.isWalkthrough ->
        append(" You are reasoning the question out together, one step at a time. Explain the step your last message was about, and say ")
          .append("nothing about the ones after it. Never name the answer.")
      request.hintLevel < HintLadder.LAST_LEVEL -> {
        append(" If they ask what a term means or how something works in general, explain that and stop there: it is not a request for a ")
          .append("hint. Don't apply it to the question.")
        append(" If they ask which answer is right, or whether a certain one is, say in one short sentence that the check tells that, and ")
          .append("ask whether they want the next hint. Say nothing else: the same words have to fit a right guess and a wrong one.")
        append(" If your last hint was a question and they answer it: when the answer is right, say so in a few words and ask what it ")
          .append("means for the question; when it is wrong or right only in part, ask one narrower question about the same thing. Say ")
          .append("nothing about the options.")
        append(" If they tell you how they reason, look at every step of it. If a step is wrong, name it as the thing to think about, ")
          .append("without correcting it. If every step holds, say that the reasoning holds and that the check has the last word: this ")
          .append("is not confirming a guess.")
        append(nextHintRule(questionHint(request, request.hintLevel + 1)))
      }
      else -> append(HINTS_ARE_OVER)
    }
  }

  private fun theory(step: Step): String = when (step) {
    is Step.ShowExample -> SHOW_EXAMPLE
    is Step.AskQuestion -> "The learner wants to check whether they have understood the theory. Ask one question about its main ideas: " +
                           "what a few lines of code print, what happens in a certain case, how two things differ, or " +
                           "what is wrong in a claim that sounds right. They must be able " +
                           "to answer in one sentence after reading, but a person who only looked through the text would have to think. " +
                           "A block of code is allowed here, four lines at most. If you have asked before, ask about another idea. Don't " +
                           "give the answer and don't explain anything yet."
    is Step.Answer -> "Answer the learner's last message. They are reading theory: there is nothing to solve here, so explain directly " +
                      "what they ask. One or two examples are enough, and a block of code, six lines at most, if it makes the answer " +
                      "clearer. If they answered your question, $VERDICT_IS_LAST Don't ask another question."
    else -> "The learner asks you to explain the theory in simpler words. Take its main idea, the one that everything else in it stands " +
            "on, and say it as to a person who has never programmed: start from the problem it solves, then give the idea as the answer " +
            "to it. Something from everyday life may help. Explain this one idea and leave the others out: they come when the learner " +
            "asks again. If you have explained it before, take the next one. Then offer to ask them a question to check themselves: " +
            "don't ask whether it is clear. 50 words at most, the offer included."
  }

  private fun hintNumber(level: Int): String = "Give hint $level of ${HintLadder.LAST_LEVEL}. "

  private fun whereItIsCovered(request: ReplyRequest): String =
    if (request.task.theory != null) "If the theory of this topic covers it, say in which part of the theory to look."
    else "If one of the topics of this stage covers it, name the topic."

  private fun nextHintRule(hint: String): String =
    " Only if they accept your offer of a hint or ask for a hint, reply with the next hint and put the command `@hint` first. " +
    "This is what the hint has to be. $hint"

  /** A model that names the verdict first sometimes comes to the opposite one while it explains. */
  private const val VERDICT_IS_LAST =
    "show in one or two sentences how the right answer comes out. Only after that, in the last sentence, compare it with the answer in " +
    "the learner's message and say whether theirs is right: a question of yours has no check that would tell them. An answer that is " +
    "vague or right only in part is not right: say which part is missing, and don't count what is not written in it. Three sentences " +
    "at most."

  private const val COULD_NOT_RUN =
    "The check could not run. It is not the learner's fault and not the point of the task, so say directly what to do, starting with " +
    "the most likely reason."

  /**
   * In a task to print two lines every example of the idea is two calls of `println`: the solution with other texts. Such an example
   * would be the walkthrough without the mark `solved with help`.
   */
  private const val NO_EXAMPLE_FOR_A_TINY_TASK =
    "Some tasks are so small that every example of their idea is their solution with other names, texts or numbers, for example a " +
    "task to print a few lines. In such a task show no code: say in one sentence that an example would already be the answer here, " +
    "and offer to go through the task together, after which it is marked as solved with help."

  private const val HINTS_ARE_OVER =
    " All the hints have been given. If they ask for one more or are still stuck, offer to go through the solution together, " +
    "step by step, and say that the task will be marked as solved with help."

  private const val SHOW_EXAMPLE =
    "The learner asks for an example. Show one small example of what the theory tells, different from the ones in it: a few short lines " +
    "of code, six at most, and one sentence about what to notice there. A block of code is allowed here. If the theory is not about " +
    "code, take an example from life. If you have shown an example before, show another idea of the theory."
}
