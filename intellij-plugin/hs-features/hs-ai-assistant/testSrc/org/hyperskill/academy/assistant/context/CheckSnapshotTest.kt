package org.hyperskill.academy.assistant.context

import com.intellij.testFramework.LightPlatformTestCase
import org.hyperskill.academy.assistant.AssistantTestCase
import org.hyperskill.academy.assistant.model.CodeLocation
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.CheckStatus

class CheckSnapshotTest : LightPlatformTestCase() {
  private val files = mapOf("main.py" to AssistantTestCase.CODE, "src/Main.java" to "class Main {\n  int a;\n  int b;\n}\n")

  fun `test error of the program`() {
    val check = snapshot(AssistantTestCase.exception)
    assertEquals(FailureKind.EXCEPTION, check.failure)
    assertEquals("Exception in test #2", check.title)
    assertEquals("ZeroDivisionError: division by zero", check.errorName)
    assertEquals(CodeLocation("main.py", 5), check.errorLocation)
    assertTrue(check.details, check.details.contains("in <module>\n"))
  }

  fun `test error of a Java program with a cause`() {
    val check = snapshot(
      CheckResult(
        CheckStatus.Failed,
        "Exception in test #1",
        details = """
          java.lang.RuntimeException: Failed
          	at Other.run(Other.java:1)
          	at Main.main(Main.java:2)
          Caused by: java.lang.NumberFormatException: For input string: "a"
          	at java.base/java.lang.Integer.parseInt(Integer.java:652)
          	at Main.read(Main.java:3)
          	... 1 more
        """.trimIndent()
      )
    )
    assertEquals(FailureKind.EXCEPTION, check.failure)
    assertEquals("java.lang.NumberFormatException: For input string: \"a\"", check.errorName)
    assertEquals(CodeLocation("src/Main.java", 3), check.errorLocation)
  }

  fun `test uncaught exception of a Java program`() {
    val message = "Exception in thread \"main\" java.util.InputMismatchException: For input string: \"a\""
    val check = snapshot(CheckResult(CheckStatus.Failed, message))
    assertEquals("java.util.InputMismatchException: For input string: \"a\"", check.errorName)
  }

  fun `test wrong answer`() {
    val check = snapshot(AssistantTestCase.wrongAnswer)
    assertEquals(FailureKind.WRONG_ANSWER, check.failure)
    assertEquals("6.0", check.expected)
    assertEquals("6", check.actual)
    assertNull(check.errorName)
    assertNull(check.errorLocation)
  }

  fun `test assertion of a test is a wrong answer`() {
    val message = "expected:<6.0> but was:<6>"
    val check = snapshot(CheckResult(CheckStatus.Failed, message, details = "org.junit.ComparisonFailure: $message"))
    assertEquals(FailureKind.WRONG_ANSWER, check.failure)
  }

  fun `test syntax error`() {
    val check = snapshot(AssistantTestCase.syntaxError)
    assertEquals(FailureKind.COMPILATION, check.failure)
    assertEquals(CodeLocation("main.py", 4), check.errorLocation)
  }

  fun `test endless program`() {
    val message = "Error in test #1\n\nIn this test, the program is running for a long time, more than 15 seconds."
    val check = snapshot(CheckResult(CheckStatus.Failed, message))
    assertEquals(FailureKind.TIMEOUT, check.failure)
  }

  fun `test check that could not run`() {
    val check = snapshot(CheckResult(CheckStatus.Unchecked, "No SDK. <a href=\"settings\">Set it up</a><br>And try again"))
    assertEquals(FailureKind.ENVIRONMENT, check.failure)
    assertFalse(check.isFailed)
    assertFalse(check.isSolved)
    assertEquals("No SDK. Set it up\nAnd try again", check.message)
  }

  fun `test escaped message`() {
    val check = snapshot(CheckResult(CheckStatus.Failed, "expected: &lt;b&gt;a&lt;/b&gt;\nbut was: &lt;i&gt;a&lt;/i&gt;"))
    assertEquals("expected: <b>a</b>\nbut was: <i>a</i>", check.message)
  }

  fun `test paths of this machine don't leave it`() {
    val paths = PathCleaner("C:/Users/Someone/IdeaProjects/Calculator", "C:\\Users\\Someone")
    assertEquals(
      "File \"task\\main.py\", line 5 in ~\\AppData\\python.py",
      paths.clean("File \"C:\\Users\\Someone\\IdeaProjects\\Calculator\\task\\main.py\", line 5 in C:\\Users\\Someone\\AppData\\python.py")
    )
    assertEquals("e: task/src/Main.kt:3:5", paths.clean("e: file:///C:/Users/Someone/IdeaProjects/Calculator/task/src/Main.kt:3:5"))
    assertEquals("C:/Users/Someone2/a.py", paths.clean("C:/Users/Someone2/a.py"))
  }

  fun `test the same problem`() {
    val first = snapshot(AssistantTestCase.exception)
    assertTrue(first.isSameProblem(snapshot(AssistantTestCase.exception)))
    assertFalse(first.isSameProblem(snapshot(AssistantTestCase.wrongAnswer)))
  }

  private fun snapshot(result: CheckResult): CheckSnapshot = CheckSnapshot.of(result, files, PathCleaner(null, null))
}
