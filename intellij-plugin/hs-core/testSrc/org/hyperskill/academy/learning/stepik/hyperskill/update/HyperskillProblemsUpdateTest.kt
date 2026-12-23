package org.hyperskill.academy.learning.stepik.hyperskill.update

import com.intellij.testFramework.LightPlatformTestCase
import com.intellij.util.ui.UIUtil
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL_TOPICS
import org.hyperskill.academy.learning.courseFormat.InMemoryTextualContents
import org.hyperskill.academy.learning.courseFormat.copy
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillProject
import org.hyperskill.academy.learning.courseFormat.tasks.RemoteEduTask
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.fileTree
import org.hyperskill.academy.learning.stepik.hyperskill.hyperskillCourseWithFiles
import org.hyperskill.academy.learning.stepik.hyperskill.update.HyperskillCourseUpdater.ProblemUpdate
import org.junit.Test
import java.util.*

/** Updates of the problems that a learner has opened one by one, in the topics or in the lesson of the old projects */
class HyperskillProblemsUpdateTest : EduTestCase() {

  @Test
  fun `test coding tasks updated`() {
    val taskFileName = "Task.txt"
    val oldText = "old text"
    val newText = "new text"

    val localCourse = courseWithFiles(courseProducer = ::HyperskillCourse) {
      lesson("Problems") {
        codeTask(taskDescription = oldText) {
          taskFile(taskFileName, oldText)
        }
        codeTask(taskDescription = oldText) {
          taskFile(taskFileName, oldText)
        }
      }
    } as HyperskillCourse
    localCourse.hyperskillProject = HyperskillProject()
    findTask(0, 0).status = CheckStatus.Solved

    updateProblems(localCourse, findLesson(0).taskList.map {
      it.toUpdate {
        descriptionText = newText
        updateDate = Date(100)
        getTaskFile(taskFileName)!!.contents = InMemoryTextualContents(newText)
      }
    })

    fileTree {
      dir("Problems") {
        dir("task1") {
          file(taskFileName, oldText)
          file("task.html", newText)
        }
        dir("task2") {
          file(taskFileName, newText)
          file("task.html", newText)
        }
      }
    }.assertEquals(LightPlatformTestCase.getSourceRoot(), myFixture)
  }

  @Test
  fun `test project with code problems updated`() {
    val taskFileName = "Task.txt"
    val oldText = "old text"
    val newText = "new text"
    val topic = "topic"

    val localCourse = hyperskillCourseWithFiles(projectId = null) {
      section(HYPERSKILL_TOPICS) {
        lesson(topic) {
          codeTask(taskDescription = oldText) {
            taskFile(taskFileName, oldText)
          }
        }
      }
    }

    updateProblems(localCourse, localCourse.getTopicsSection()!!.getLesson(topic)!!.taskList.map {
      it.toUpdate {
        descriptionText = newText
        updateDate = Date(100)
        getTaskFile(taskFileName)!!.contents = InMemoryTextualContents(newText)
      }
    })

    fileTree {
      dir(HYPERSKILL_TOPICS) {
        dir("topic") {
          dir("task1") {
            file(taskFileName, newText)
            file("task.html", newText)
          }
        }
      }
      file("build.gradle")
      file("settings.gradle")
    }.assertEquals(LightPlatformTestCase.getSourceRoot(), myFixture)
  }

  @Test
  fun `test project with edu problems updated`() {
    val taskFileName = "Task.txt"
    val oldText = "old text"
    val newText = "new text"
    val topic = "topic"

    val localCourse = hyperskillCourseWithFiles(projectId = null) {
      section(HYPERSKILL_TOPICS) {
        lesson(topic) {
          eduTask(taskDescription = oldText) {
            taskFile(taskFileName, oldText)
            taskFile("build.gradle")
          }
        }
      }
    }

    updateProblems(localCourse, localCourse.getTopicsSection()!!.getLesson(topic)!!.taskList.map {
      it.toUpdate {
        descriptionText = newText
        updateDate = Date(100)
        getTaskFile(taskFileName)!!.contents = InMemoryTextualContents(newText)
      }
    })

    fileTree {
      dir(HYPERSKILL_TOPICS) {
        dir("topic") {
          dir("task1") {
            file(taskFileName, newText)
            file("task.html", newText)
            file("build.gradle")
          }
        }
      }
      file("build.gradle")
      file("settings.gradle")
    }.assertEquals(LightPlatformTestCase.getSourceRoot(), myFixture)
  }

  @Test
  fun `test project with remote edu problems updated`() {
    val taskFileName = "Task.txt"
    val oldText = "old text"
    val oldCheckProfile = "old check profile"
    val newText = "new text"
    val newCheckProfile = "new check profile"
    val topic = "topic"

    val localCourse = hyperskillCourseWithFiles(projectId = null) {
      section(HYPERSKILL_TOPICS) {
        lesson(topic) {
          remoteEduTask(taskDescription = oldText, checkProfile = oldCheckProfile) {
            taskFile(taskFileName, oldText)
            taskFile("build.gradle")
          }
        }
      }
    }

    val tasks = localCourse.getTopicsSection()!!.getLesson(topic)!!.taskList
    updateProblems(localCourse, tasks.map {
      (it as RemoteEduTask).toUpdate {
        descriptionText = newText
        checkProfile = newCheckProfile
        updateDate = Date(100)
        getTaskFile(taskFileName)!!.contents = InMemoryTextualContents(newText)
      }
    })

    fileTree {
      dir(HYPERSKILL_TOPICS) {
        dir("topic") {
          dir("task1") {
            file(taskFileName, newText)
            file("task.html", newText)
            file("build.gradle")
          }
        }
      }
      file("build.gradle")
      file("settings.gradle")
    }.assertEquals(LightPlatformTestCase.getSourceRoot(), myFixture)


    val task = localCourse.getTopicsSection()!!.getLesson(topic)!!.taskList[0] as RemoteEduTask
    assertEquals(newCheckProfile, task.checkProfile)
  }

  private fun <T : Task> T.toUpdate(changeTask: T.() -> Unit): ProblemUpdate {
    val remoteTask = copy()
    remoteTask.changeTask()
    remoteTask.init(parent, false)
    return ProblemUpdate(this, remoteTask)
  }

  private fun updateProblems(localCourse: HyperskillCourse, updates: List<ProblemUpdate>) {
    HyperskillCourseUpdater(project, localCourse).doUpdate(null, updates)
    // `doUpdate` schedules a part of the work with `invokeLater`, e.g. the navigation to the updated task
    UIUtil.dispatchAllInvocationEvents()
  }
}
