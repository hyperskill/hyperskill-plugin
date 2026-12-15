package org.hyperskill.academy.assistant

import com.intellij.openapi.fileTypes.PlainTextLanguage
import com.intellij.openapi.util.registry.Registry
import com.intellij.testFramework.PlatformTestUtil
import org.hyperskill.academy.assistant.editor.LineHints
import org.hyperskill.academy.assistant.model.AssistantSession
import org.hyperskill.academy.assistant.model.ChatMessage
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.checker.CheckUtils
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.CheckResultDiff
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.DescriptionFormat
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillStage
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillTopic
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.navigation.NavigationUtils
import org.hyperskill.academy.learning.stepik.hyperskill.hyperskillCourseWithFiles

/**
 * A project of three stages with one file. The learner is on the second stage.
 */
abstract class AssistantTestCase : EduTestCase() {
  internal val service: AssistantService get() = AssistantService.getInstance(project)
  internal val session: AssistantSession get() = service.session ?: error("No task is open in the assistant")
  internal val lastMessage: ChatMessage get() = session.messages.last()

  protected lateinit var stage: Task

  override fun setUp() {
    super.setUp()
    Registry.get("hyperskill.assistant.enabled").setValue(true, testRootDisposable)
    stage = createProject()
    NavigationUtils.navigateToTask(project, stage.lesson.taskList.first())
    NavigationUtils.navigateToTask(project, stage, stage.lesson.taskList.first())
  }

  override fun tearDown() {
    try {
      service.cleanUpState()
      LineHints.getInstance(project).clear()
    }
    catch (e: Throwable) {
      addSuppressedException(e)
    }
    finally {
      super.tearDown()
    }
  }

  private fun createProject(): Task {
    val course = hyperskillCourseWithFiles(name = "Statistics Calculator", language = PlainTextLanguage.INSTANCE) {
      frameworkLesson("Statistics Calculator", isTemplateBased = false) {
        eduTask("Sum", stepId = 1) {
          taskFile("main.py", CODE)
        }
        eduTask("Average", stepId = 2, taskDescription = STATEMENT, taskDescriptionFormat = DescriptionFormat.HTML) {
          taskFile("main.py", CODE)
          taskFile("hidden.py", "secret = 42", visible = false)
          dir("tests") {
            taskFile("test_main.py", "assert average([]) == 0", visible = false)
          }
        }
        eduTask("Median", stepId = 3) {
          taskFile("main.py", CODE)
        }
      }
    }
    course.hyperskillProject?.title = "Statistics Calculator"
    val lesson = course.getProjectLesson() ?: error("No stages")
    course.stages = lesson.taskList.mapIndexed { index, task ->
      HyperskillStage(index + 1, task.name, task.id, isStageCompleted = index == 0)
    }
    course.taskToTopics[1] = listOf(HyperskillTopic().apply { title = "Lists" })
    return lesson.taskList[1]
  }

  protected val course: HyperskillCourse get() = getCourse() as HyperskillCourse

  internal fun waitForReply(): ChatMessage {
    PlatformTestUtil.waitWithEventsDispatching("No reply of the assistant", { !service.isThinking }, 10)
    return lastMessage
  }

  internal fun finishCheck(result: CheckResult): ChatMessage {
    service.checkStarted(stage)
    stage.status = result.status
    service.checkFinished(stage, result)
    return waitForReply()
  }

  companion object {
    const val CODE = """def total(numbers):
    return sum(numbers)

def average(numbers):
    return total(numbers) / len(numbers)
"""

    const val STATEMENT = """<h5>Objective</h5>
<p>Write the function <code>average(numbers)</code>. For an empty list return <code>0</code>.</p>
<h5>Example</h5>
<pre><code class="language-python">average([5, 7])  # 6.0
average([])      # 0</code></pre>
<p><img alt="A chart" src="https://example.com/chart.png"/></p>"""

    val exception: CheckResult
      get() = CheckResult(
        CheckStatus.Failed,
        message = "Exception in test #2",
        details = """
          Traceback (most recent call last):
            File "C:\Users\someone\project\task\tests\test_main.py", line 1, in <module>
              assert average([]) == 0
            File "C:\Users\someone\project\task\main.py", line 5, in average
              return total(numbers) / len(numbers)
          ZeroDivisionError: division by zero
        """.trimIndent()
      )

    val syntaxError: CheckResult
      get() = CheckResult(
        CheckStatus.Failed,
        message = CheckUtils.SYNTAX_ERROR_MESSAGE,
        details = "  File \"main.py\", line 4\n    def average(numbers)\n                        ^\nSyntaxError: expected ':'"
      )

    val wrongAnswer: CheckResult
      get() = CheckResult(CheckStatus.Failed, message = "Wrong answer in test #1", diff = CheckResultDiff(expected = "6.0", actual = "6"))
  }
}
