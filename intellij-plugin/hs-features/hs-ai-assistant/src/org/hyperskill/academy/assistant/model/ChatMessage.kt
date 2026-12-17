package org.hyperskill.academy.assistant.model

/**
 * A line in one of the files of a task. [line] counts from 1, as the learner sees it in the editor.
 */
internal data class CodeLocation(val file: String, val line: Int)

/**
 * Ties a message to the hint ladder and to the code.
 *
 * @param level the step of the ladder, `null` if the message is not a hint, for example an explanation of a compiler error
 * @param location the line the message is shown at, if it is about one line
 */
internal data class HintMark(val level: Int?, val location: CodeLocation?)

internal enum class Author {
  ASSISTANT,
  LEARNER,

  /** The plugin itself, for example when the live model has failed. */
  PLUGIN
}

/**
 * One message of the conversation. The assistant's message is filled in while the reply arrives, so it is mutable.
 * Read and changed on the EDT only.
 */
internal class ChatMessage private constructor(val author: Author, text: String, isComplete: Boolean, val pressed: QuickReply?) {
  var text: String = text
    private set

  var isComplete: Boolean = isComplete
    private set

  var hint: HintMark? = null
    private set

  /** Ready answers to the question that this message asks. They are shown only while the message is the last one. */
  var replies: List<QuickReply> = emptyList()
    private set

  fun showPart(text: String) {
    this.text = text
  }

  fun complete(text: String, hint: HintMark? = null, replies: List<QuickReply> = emptyList()) {
    this.text = text
    this.hint = hint
    this.replies = replies
    isComplete = true
  }

  companion object {
    fun fromLearner(text: String): ChatMessage = ChatMessage(Author.LEARNER, text, true, null)
    fun fromLearner(reply: QuickReply): ChatMessage = ChatMessage(Author.LEARNER, reply.text, true, reply)
    fun expectedFromAssistant(): ChatMessage = ChatMessage(Author.ASSISTANT, "", false, null)
    fun fromAssistant(text: String, replies: List<QuickReply> = emptyList()): ChatMessage =
      ChatMessage(Author.ASSISTANT, "", false, null).also { it.complete(text, null, replies) }
    fun note(text: String): ChatMessage = ChatMessage(Author.PLUGIN, text, true, null)
  }
}
