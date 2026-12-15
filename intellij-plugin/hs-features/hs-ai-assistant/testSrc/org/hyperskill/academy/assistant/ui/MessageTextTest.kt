package org.hyperskill.academy.assistant.ui

import org.hyperskill.academy.assistant.AssistantTestCase
import org.junit.Test

class MessageTextTest : AssistantTestCase() {

  @Test
  fun `test a long line of code doesn't make the message wider than its place`() {
    val message = MessageText()
    message.showMarkdown(LONG_LINE_OF_CODE)
    for (width in listOf(220, 340)) {
      message.setSize(width, message.heightForWidth(width))
      val ends = (0..message.document.length).map { message.modelToView2D(it) }
      assertTrue("The text takes ${ends.maxOf { it.maxX }} of $width", ends.all { it.maxX <= width + 1 })
      assertTrue("The text takes ${ends.maxOf { it.maxY }} of ${message.height} in height", ends.all { it.maxY <= message.height + 1 })
    }
  }

  companion object {
    val LONG_LINE_OF_CODE = """
      |A similar example with another type of value: to keep a temperature, write the number at once.
      |```java
      |double temperature = 21.5;
      |if (temperature > 20) {
      |    System.out.println("It is " + temperature + " degrees in " + city + ", so it is warm there");
      |}
      |```
      |A variable gets a value of its own type, and a conversion is needed only for a text that has to become a number.
    """.trimMargin()
  }
}
