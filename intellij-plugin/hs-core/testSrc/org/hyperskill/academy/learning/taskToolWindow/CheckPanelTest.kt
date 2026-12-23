package org.hyperskill.academy.learning.taskToolWindow

import com.intellij.openapi.ui.LabeledComponent
import com.intellij.util.ui.UIUtil
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.courseFormat.CheckFeedback
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.CheckResultDiff
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.stepik.hyperskill.hyperskillCourseWithFiles
import org.hyperskill.academy.learning.taskToolWindow.ui.LightColoredActionLink
import org.hyperskill.academy.learning.taskToolWindow.ui.check.CheckMessagePanel
import org.hyperskill.academy.learning.taskToolWindow.ui.check.CheckPanel
import org.junit.Test
import java.awt.Component
import java.awt.Container
import java.awt.Rectangle
import java.util.*
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.SwingUtilities

class CheckPanelTest : EduTestCase() {

  override fun createCourse() {
    hyperskillCourseWithFiles {
      frameworkLesson("lesson1") {
        eduTask("task1", stepId = 1) {
          taskFile("task.txt")
        }
        eduTask("task2", stepId = 2) {
          taskFile("task.txt")
        }
      }
    }
  }

  @Test
  fun `links stand in the row of the buttons`() {
    val panel = createPanel(solvedTask("<html>Correct solution</html>"), width = 900)

    assertEquals(listOf("Open on Hyperskill", "Peek Solution"), panel.links().map { it.text })
    val buttons = panel.buttons().map { panel.placeOf(it) }
    assertEquals("Check and Next", 2, buttons.size)
    for (link in panel.links().map { panel.placeOf(it, insideBorder = true) }) {
      assertTrue("The link should be to the right of the buttons: $link, $buttons", buttons.all { link.x >= it.x + it.width })
      assertTrue("The link should be level with the buttons: $link, $buttons", buttons.all { kotlin.math.abs(link.centerY - it.centerY) <= 1 })
    }
  }

  @Test
  fun `links go under the buttons in a narrow tool window`() {
    val task = solvedTask("<html>Correct solution</html>")
    val wide = createPanel(task, width = 900)
    val heightOfOneRow = wide.preferredSize.height

    val panel = createPanel(task, width = wide.buttons().maxOf { wide.placeOf(it).run { x + width } } + 100)

    val bottomOfButtons = panel.buttons().maxOf { panel.placeOf(it).run { y + height } }
    for (link in panel.links().map { panel.placeOf(it, insideBorder = true) }) {
      assertTrue("The link should be under the buttons: $link, $bottomOfButtons", link.y >= bottomOfButtons)
      assertTrue("The link should be seen: $link", link.x >= 0 && link.x + link.width <= panel.width && link.y + link.height <= panel.height)
    }
    assertTrue("The panel should have place for the second row", panel.preferredSize.height > heightOfOneRow)
  }

  @Test
  fun `no solution to look at until the task is solved`() {
    val task = findTask(0, 0)
    assertEquals(listOf("Open on Hyperskill"), createPanel(task, width = 900).links().map { it.text })

    task.status = CheckStatus.Failed
    val panel = createPanel(task, width = 900)
    assertEquals(listOf("Open on Hyperskill"), panel.links().map { it.text })

    task.status = CheckStatus.Solved
    panel.updateCheckDetails(task, CheckResult.SOLVED)
    assertEquals(listOf("Open on Hyperskill", "Peek Solution"), panel.links().map { it.text })
    // A new check or a reset of the task
    panel.readyToCheck()
    assertEquals(listOf("Open on Hyperskill"), panel.links().map { it.text })
  }

  @Test
  fun `all the links that go on with the message are seen`() {
    val task = findTask(0, 0)
    task.status = CheckStatus.Failed
    val result = CheckResult(CheckStatus.Failed, "The numbers differ", details = "A long story", diff = CheckResultDiff("3", "4"))

    val panel = createPanel(task, width = 900)
    panel.updateCheckDetails(task, result)
    panel.layOut(900)

    val places = panel.links().associate { it.text to panel.placeOf(it) }
    assertEquals(setOf("Show Full Feedback...", "Compare Outputs...", "Open on Hyperskill"), places.keys)
    assertTrue("All the links should have a place: $places", places.values.all { it.width > 0 && it.height > 0 })
    assertFalse("They shouldn't cover each other: $places", places.getValue("Show Full Feedback...").intersects(places.getValue("Compare Outputs...")))
  }

  @Test
  fun `result is not repeated in words`() {
    for (message in listOf("<html>Correct solution</html>", "Wrong solution", "Incorrect solution", "Incorrect", "")) {
      assertFalse("`$message` says no more than the line above", CheckMessagePanel.create(CheckResult(CheckStatus.Solved, message)).isVisible)
    }
    for (message in listOf("<html>Correct! The % operator gives the remainder</html>", "Wrong answer in test #1")) {
      assertTrue("`$message` is a comment", CheckMessagePanel.create(CheckResult(CheckStatus.Solved, message)).isVisible)
    }
  }

  @Test
  fun `outputs are shown without a comment`() {
    val panel = CheckMessagePanel.create(CheckResult(CheckStatus.Failed, "Incorrect", diff = CheckResultDiff("3", "4")))

    assertTrue(panel.isVisible)
    val shown = panel.components.filter { it.isVisible }
    assertEquals("Only the expected and the actual output", 2, shown.filterIsInstance<LabeledComponent<*>>().size)
    assertEquals(2, shown.size)
  }

  private fun solvedTask(message: String): Task = findTask(0, 0).apply {
    status = CheckStatus.Solved
    feedback = CheckFeedback(Date(), CheckResult(CheckStatus.Solved, message))
  }

  private fun createPanel(task: Task, width: Int): CheckPanel {
    val panel = CheckPanel(project, testRootDisposable)
    panel.updateCheckPanel(task)
    panel.layOut(width)
    return panel
  }

  /** As the tool window does it: the first time the height is asked for, the width isn't known yet */
  private fun CheckPanel.layOut(width: Int) {
    repeat(2) {
      setSize(width, preferredSize.height)
      layOutRecursively(this)
    }
  }

  private fun layOutRecursively(container: Container) {
    container.doLayout()
    container.components.filterIsInstance<Container>().forEach { layOutRecursively(it) }
  }

  private fun CheckPanel.links(): List<LightColoredActionLink> =
    UIUtil.findComponentsOfType(this, LightColoredActionLink::class.java).filter { isSeen(it) }

  private fun CheckPanel.buttons(): List<JButton> =
    UIUtil.findComponentsOfType(this, JButton::class.java).filter { it !is LightColoredActionLink && isSeen(it) }

  private fun CheckPanel.isSeen(component: Component): Boolean =
    generateSequence(component) { it.parent }.takeWhile { it !== this }.all { it.isVisible }

  private fun CheckPanel.placeOf(component: JComponent, insideBorder: Boolean = false): Rectangle {
    val place = Rectangle(component.size)
    if (insideBorder) {
      val insets = component.insets
      place.setBounds(insets.left, insets.top, component.width - insets.left - insets.right, component.height - insets.top - insets.bottom)
    }
    return SwingUtilities.convertRectangle(component, place, this)
  }
}
