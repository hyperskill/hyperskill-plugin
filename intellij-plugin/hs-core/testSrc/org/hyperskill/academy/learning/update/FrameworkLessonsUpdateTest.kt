package org.hyperskill.academy.learning.update

import com.intellij.testFramework.LightPlatformTestCase
import com.intellij.testFramework.runInEdtAndWait
import org.hyperskill.academy.learning.*
import org.hyperskill.academy.learning.actions.NextTaskAction
import org.hyperskill.academy.learning.actions.PreviousTaskAction
import org.hyperskill.academy.learning.configurators.FakeGradleBasedLanguage
import org.hyperskill.academy.learning.courseFormat.*
import org.hyperskill.academy.learning.courseFormat.ext.allTasks
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillProject
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillStage
import org.hyperskill.academy.learning.courseFormat.tasks.EduTask
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.courseGeneration.GeneratorUtils.createChildFile
import org.hyperskill.academy.learning.framework.FrameworkLessonManager
import org.junit.Before
import org.junit.Test
import java.util.*
import java.util.concurrent.TimeUnit.MINUTES

class FrameworkLessonsUpdateTest : UpdateTestBase() {

  @Before
  fun prepare() {
    initiateLocalCourse()
  }

  // TODO check local files after RevertTaskAction.ACTION_ID. Should be done after EDU-6365. Also, when revert works with non-editable files (no ticket by now)

  @Test
  fun `update unmodified next task`() {
    updateCourse {
      task2.mainFile.textContents = "fun taskMod2() {}"

      task2.nonEditFile.textContents = "val p = 141"
      task2.nonEditFile.isEditable = true

      task2.testsFile.textContents = "fun test2Mod() {}"
    }
    next()
    assertTaskFolder {
      file("Task.kt", "fun task() {}") // this propagatable file is propagated from the task1
      file("NonEdit.kt", "val p = 141")
      file("Tests2.kt", "fun test2Mod() {}")
    }
    assertContentsEqual(localCourse.task2, "Task.kt", "fun taskMod2() {}")
  }

  @Test
  fun `update modified next task`() {
    // modify next task
    next()
    typeText()
    previous()

    updateCourse {
      task2.mainFile.textContents = "fun taskMod2() {}"

      task2.nonEditFile.textContents = "val p = 141"
      task2.nonEditFile.isEditable = true
    }

    next()
    assertTaskFolder {
      file("Task.kt", "/*comment*/fun task() {}") // this propagatable file is already changed by a user, so it is not updated
      file("NonEdit.kt", "val p = 141")
      file("Tests2.kt", "fun test2() {}")
    }
  }

  @Test
  fun `update unmodified previous task`() {
    next()

    updateCourse {
      task1.mainFile.textContents = "fun taskMod1() {}"
      task1.nonEditFile.textContents = "val p = 141"
    }

    assertTaskFolder {
      file("Task.kt", "fun taskMod1() {}") // we see updated code because the task is not modified, so code must be propagated
      file("NonEdit.kt", "val p = 42")
      file("Tests2.kt", "fun test2() {}")
    }
    previous()
    assertTaskFolder {
      file("Task.kt", "fun taskMod1() {}") // we see updated code because the task was not modified
      file("NonEdit.kt", "val p = 141") // new version of the file
      file("Tests1.kt", "fun test1() {}")
    }
  }

  @Test
  fun `update modified previous task`() {
    typeText()

    next()

    updateCourse {
      task1.mainFile.textContents = "fun taskMod1() {}"
      task1.nonEditFile.textContents = "val p = 141"
    }

    assertTaskFolder {
      file("Task.kt", "/*comment*/fun task() {}")
      file("NonEdit.kt", "val p = 42")
      file("Tests2.kt", "fun test2() {}")
    }
    previous()
    assertTaskFolder {
      file("Task.kt", "/*comment*/fun task() {}") // we see user's modifications and not the updated code
      file("NonEdit.kt", "val p = 141") // new version of the non-propagatable file
      file("Tests1.kt", "fun test1() {}")
    }
  }

  @Test
  fun `update unmodified current task if it is first`() {
    updateCourse {
      task1.mainFile.textContents = "fun taskMod1() {}"

      task1.nonEditFile.textContents = "val p = 141"
      // make the file propagatable
      task1.nonEditFile.isEditable = true
      task2.nonEditFile.isEditable = true
      task3.nonEditFile.isEditable = true
    }

    assertTaskFolder {
      file("Task.kt", "fun taskMod1() {}")
      file(
        "NonEdit.kt",
        "val p = 141"
      ) // the file became propagatable after the update, but the task is not modified, so we see the new text
      file("Tests1.kt", "fun test1() {}")
    }
  }

  @Test
  fun `update unmodified current task if it is second`() {
    next()
    updateCourse {
      task2.mainFile.textContents = "fun taskMod1() {}"

      task2.nonEditFile.textContents = "val p = 141"
      // make the file propagatable
      task2.nonEditFile.isEditable = true
      task3.nonEditFile.isEditable = true
    }

    assertTaskFolder {
      file("Task.kt", "fun task() {}") // we propagate from the previous task
      file("NonEdit.kt", "val p = 141") // the file became propagatable after the update, so we take its first propagatable text
      file("Tests2.kt", "fun test2() {}")
    }
  }

  @Test
  fun `update modified current task`() {
    typeText()
    updateCourse {
      task1.mainFile.textContents = "fun taskMod1() {}"

      task1.nonEditFile.textContents = "val p = 141"
      // make the file propagatable
      task1.nonEditFile.isEditable = true
      task2.nonEditFile.isEditable = true
      task3.nonEditFile.isEditable = true
    }

    assertTaskFolder {
      file("Task.kt", "/*comment*/fun task() {}")
      file(
        "NonEdit.kt",
        "val p = 141"
      ) // the file became propagatable after the update, but it was not modified, so we see its new contents
      file("Tests1.kt", "fun test1() {}")
    }
  }

  @Test
  fun `update description`() {
    updateCourse {
      task1.descriptionText = "New Description"
      task2.descriptionFormat = DescriptionFormat.MD
    }

    with(localCourse) {
      assertEquals(Date(MINUTES.toMillis(2)), task1.updateDate)
      assertEquals(Date(MINUTES.toMillis(2)), task2.updateDate)
      assertEquals("New Description", task1.descriptionText)
      assertEquals(DescriptionFormat.MD, task2.descriptionFormat)
    }
  }

  @Test
  fun `add new task file`() {
    updateCourse {
      task1.addTaskFile(TaskFile("NewFileProp.kt", "boo 1"))
      task1.addTaskFile(TaskFile("NewFileNonProp.kt", "boo 1", isVisible = false))

      task2.addTaskFile(TaskFile("NewFileProp.kt", "boo 2"))
      task2.addTaskFile(TaskFile("NewFileNonProp.kt", "boo 2", isVisible = false))

      task3.addTaskFile(TaskFile("NewFileProp.kt", "boo 3"))
      task3.addTaskFile(TaskFile("NewFileNonProp.kt", "boo 3", isVisible = false))
    }

    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 41")
      file("Tests1.kt", "fun test1() {}")
      file("NewFileProp.kt", "boo 1")
      file("NewFileNonProp.kt", "boo 1")
    }

    next()

    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 42")
      file("Tests2.kt", "fun test2() {}")
      file("NewFileProp.kt", "boo 1")
      file("NewFileNonProp.kt", "boo 2")
    }

    localCourse.allTasks.forEach { task ->
      task.taskFiles.values.forEach { taskFile ->
        assertFalse("Task files are not created by learners", taskFile.isLearnerCreated)
      }
    }
  }

  @Test
  fun `remove task file`() {
    // add one more propagatable file to the lesson so that we can remove it
    with(localCourse) {
      task1.addTaskFile(TaskFile("Task2.kt", "boo 1"))
      task2.addTaskFile(TaskFile("Task2.kt", "boo 2"))
      task3.addTaskFile(TaskFile("Task2.kt", "boo 3"))
    }

    updateCourse {
      task1.removeTaskFile("NonEdit.kt")
      task1.removeTaskFile("Task2.kt")

      task2.removeTaskFile("NonEdit.kt")
      task2.removeTaskFile("Task2.kt")

      task3.removeTaskFile("NonEdit.kt")
      task3.removeTaskFile("Task2.kt")
    }

    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("Tests1.kt", "fun test1() {}")
    }

    next()

    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("Tests2.kt", "fun test2() {}")
    }
  }

  @Test
  fun `test check current task index and task record saved`() {
    // Simulate a project migrated from the old integer-keyed framework storage, where task1
    // carries a legacy record id. Production navigation no longer assigns record (it is only
    // preserved or cleared), so the test seeds it directly instead of relying on a test-only branch.
    val legacyRecord = localCourse.task1.index
    localCourse.task1.record = legacyRecord

    next()

    val taskRecordIndexBeforeUpdate = localCourse.task1.record

    assertEquals(1, frameworkLesson.currentTaskIndex)
    assertNotSame(-1, taskRecordIndexBeforeUpdate)
    assertEquals("Record must survive navigation", legacyRecord, taskRecordIndexBeforeUpdate)

    val taskText = "fun foo2() {}"
    val testText = """
      fun test1() {}
      fun test2() {}
    """.trimIndent()

    updateCourse {
      task2.mainFile.textContents = taskText
      task2.testsFile.textContents = testText
    }

    assertEquals(1, frameworkLesson.currentTaskIndex)
    assertEquals("Record index should be preserved after update", taskRecordIndexBeforeUpdate, localCourse.task1.record)
  }

  @Test
  fun `new tasks in the end of framework lessons update correctly`() {
    updateCourse {
      val newTask = EduTask("task4").apply {
        id = 4
        description = "Old Description"
        descriptionFormat = DescriptionFormat.HTML
      }
      newTask.addTaskFile(TaskFile("Task.kt", "fun task() {}"))
      newTask.addTaskFile(TaskFile("NonEdit.kt", "val p = 44").apply {
        isEditable = false
      })
      lessons[0].addTask(newTask)

      stages += HyperskillStage(4, "", 4)
    }

    assertEquals(4, localCourse.taskList.size)

    next()
    next()
    next()
    assertTaskFolderWithoutCourseFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 44")
    }
  }

  @Test
  fun `modifying non-propagatable file only on the 3 step`() {
    next()
    next()

    updateCourse {
      // This file was not modified by a user in the first and the second step
      // Its new text must be propagated from the first to the third step
      task1.mainFile.textContents = "fun task() {text_for_learner_updated}"
    }

    assertTaskFolder {
      file("Task.kt", "fun task() {text_for_learner_updated}")
      file("NonEdit.kt", "val p = 43")
      file("Tests3.kt", "fun test3() {}")
    }
  }

  @Test
  fun `file is removed, but has changes on the 1st step`() {
    with(localCourse) {
      task1.addTaskFile(TaskFile("Task2.kt", "boo 1"))
      task2.addTaskFile(TaskFile("Task2.kt", "boo 2"))
      task3.addTaskFile(TaskFile("Task2.kt", "boo 3"))
    }
    createChildFile(project, project.courseDir.findFileByRelativePath("lesson1/task")!!, "Task2.kt", InMemoryTextualContents("boo 1"))
    typeText("Task2.kt")

    next()
    next()
    updateCourse {
      // the Task2.kt file is removed, but it was changed by a user, so we expect it to stay
      task1.removeTaskFile("Task2.kt")
      task2.removeTaskFile("Task2.kt")
      task3.removeTaskFile("Task2.kt")
    }

    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 43")
      file("Tests3.kt", "fun test3() {}")

      // Task2.kt is propagated
      file("Task2.kt", "/*comment*/boo 1")
    }

    previous()

    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 42")
      file("Tests2.kt", "fun test2() {}")

      // Task2.kt is propagated
      file("Task2.kt", "/*comment*/boo 1")
    }

    previous()

    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 41")
      file("Tests1.kt", "fun test1() {}")

      // Although Task2.kt is removed from the course, it is here because the user had modifications for it
      file("Task2.kt", "/*comment*/boo 1")
    }
  }

  @Test
  fun `file is removed but has changes on the 1rst and 3rd step`() {
    with(localCourse) {
      task1.addTaskFile(TaskFile("Task2.kt", "boo 1"))
      task2.addTaskFile(TaskFile("Task2.kt", "boo 2"))
      task3.addTaskFile(TaskFile("Task2.kt", "boo 3"))
    }
    createChildFile(project, project.courseDir.findFileByRelativePath("lesson1/task")!!, "Task2.kt", InMemoryTextualContents("boo 1"))

    typeText("Task2.kt")
    next()
    next()
    typeText("Task2.kt")

    updateCourse {
      // the Task2.kt file is removed, but it was changed by a user, so we expect it to stay
      task1.removeTaskFile("Task2.kt")
      task2.removeTaskFile("Task2.kt")
      task3.removeTaskFile("Task2.kt")
    }

    // 3rd step
    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 43")
      file("Tests3.kt", "fun test3() {}")

      // file Task2.kt is here because it has modifications of it by user on the third step
      file("Task2.kt", "/*comment*//*comment*/boo 1")
    }

    previous()

    // 2nd step
    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 42")
      file("Tests2.kt", "fun test2() {}")

      // Task2.kt is propagated
      file("Task2.kt", "/*comment*/boo 1")
    }

    previous()

    // 1st step
    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 41")
      file("Tests1.kt", "fun test1() {}")

      // file Task2.kt is here because it has modifications of it by the user on the first step
      file("Task2.kt", "/*comment*/boo 1")
    }
  }

  @Test
  fun `removed file the learner never changed does not come back on the stages it was carried to`() {
    with(localCourse) {
      task1.addTaskFile(TaskFile("Task2.kt", "boo 1"))
      task2.addTaskFile(TaskFile("Task2.kt", "boo 2"))
      task3.addTaskFile(TaskFile("Task2.kt", "boo 3"))
    }
    createChildFile(project, project.courseDir.findFileByRelativePath("lesson1/task")!!, "Task2.kt", InMemoryTextualContents("boo 1"))

    // Task2.kt is carried to the 2nd and 3rd steps with the text of the 1st one, which differs from their own templates
    next()
    next()
    updateCourse {
      task1.removeTaskFile("Task2.kt")
      task2.removeTaskFile("Task2.kt")
      task3.removeTaskFile("Task2.kt")
    }

    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 43")
      file("Tests3.kt", "fun test3() {}")
    }

    previous()

    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 42")
      file("Tests2.kt", "fun test2() {}")
    }

    previous()

    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 41")
      file("Tests1.kt", "fun test1() {}")
    }

    next()

    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 42")
      file("Tests2.kt", "fun test2() {}")
    }

    next()

    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 43")
      file("Tests3.kt", "fun test3() {}")
    }
  }

  @Test
  fun `removed author file that an outside tool brings back unchanged is not a learner file`() {
    with(localCourse) {
      task1.addTaskFile(TaskFile("Task2.kt", "boo 1"))
      task2.addTaskFile(TaskFile("Task2.kt", "boo 2"))
      task3.addTaskFile(TaskFile("Task2.kt", "boo 3"))
    }
    val taskDir = project.courseDir.findFileByRelativePath("lesson1/task")!!
    createChildFile(project, taskDir, "Task2.kt", InMemoryTextualContents("boo 1"))

    updateCourse {
      task1.removeTaskFile("Task2.kt")
      task2.removeTaskFile("Task2.kt")
      task3.removeTaskFile("Task2.kt")
    }
    assertNull("The update removes the unchanged author file", taskDir.findChild("Task2.kt"))

    // Without the file listener, as the extension for VS Code or git would do it:
    // the author's old file comes back, and the learner creates a file of their own
    createChildFile(project, taskDir, "Task2.kt", InMemoryTextualContents("boo 1"))
    createChildFile(project, taskDir, "Learner.kt", InMemoryTextualContents("fun learner() {}"))

    val state = FrameworkLessonManager.getInstance(project).getTaskState(frameworkLesson, localCourse.task1)
    assertFalse("The author removed Task2.kt and the learner never changed it", "Task2.kt" in state)
    assertEquals("fun learner() {}", state["Learner.kt"])
  }

  @Test
  fun `user creates file and then gets the same on update`() {
    withVirtualFileListener(localCourse) {
      val taskDir = project.courseDir.findFileByRelativePath("lesson1/task")!!
      createChildFile(project, taskDir, "NewFile.kt", InMemoryTextualContents("user contents"))
    }

    next()
    typeText("NewFile.kt")

    updateCourse {
      task1.addTaskFile(TaskFile("NewFile.kt", "author contents 1"))
      task2.addTaskFile(TaskFile("NewFile.kt", "author contents 2"))
      task3.addTaskFile(TaskFile("NewFile.kt", "author contents 3"))
    }

    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 42")
      file("Tests2.kt", "fun test2() {}")
      file("NewFile.kt", "/*comment*/user contents")
    }

    previous()

    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 41")
      file("Tests1.kt", "fun test1() {}")
      file("NewFile.kt", "user contents")
    }

    // TODO after revert action we should see the contents from the course update. Now just test what is inside:

    assertContentsEqual(localCourse.task1, "NewFile.kt", InMemoryTextualContents("author contents 1"))
    assertContentsEqual(localCourse.task2, "NewFile.kt", InMemoryTextualContents("author contents 2"))
    assertContentsEqual(localCourse.task3, "NewFile.kt", InMemoryTextualContents("author contents 3"))
  }

  @Test
  fun `update task name`() {
    fun assertRenamedTaskFolder(step: Int) {
      fileTree {
        dir("lesson1") {
          dir("task") {
            file("Task.kt")
            file("Tests$step.kt")
            file("NonEdit.kt")
          }
          dir("task1 renamed") {
            file("task.html")
            file("task-info.yaml")
            file("task-remote-info.yaml")
          }
          dir("task2 renamed") {
            file("task.html")
            file("task-info.yaml")
            file("task-remote-info.yaml")
          }
          dir("task3 renamed") {
            file("task.html")
            file("task-info.yaml")
            file("task-remote-info.yaml")
          }
          file("lesson-info.yaml")
          file("lesson-remote-info.yaml")
        }
        file("build.gradle")
        file("settings.gradle")
        file("course-info.yaml")
        file("course-remote-info.yaml")
      }.assertEquals(LightPlatformTestCase.getSourceRoot(), myFixture)
    }

    updateCourse {
      task1.name = "task1 renamed"
      task2.name = "task2 renamed"
      task3.name = "task3 renamed"
    }

    assertEquals(localCourse.task1.name, "task1 renamed")

    assertRenamedTaskFolder(1)
    next()
    assertRenamedTaskFolder(2)
    next()
    assertRenamedTaskFolder(3)
  }

  @Test
  fun `update lesson name`() {
    localCourse.task1.status = CheckStatus.Solved
    localCourse.task2.status = CheckStatus.Failed

    updateCourse(toRemoteCourse {
      lessons[0].name = "lesson1 renamed"
    })

    assertEquals("lesson1 renamed", localCourse.lessons[0].name)
    assertNull(findFileOrNull("lesson1"))
    assertNotNull(findFileOrNull("lesson1 renamed/task/Task.kt"))
    assertNotNull(findFileOrNull("lesson1 renamed/task2/task.html"))
    assertEquals(CheckStatus.Solved, localCourse.task1.status)
    assertEquals(CheckStatus.Failed, localCourse.task2.status)
  }

  @Test
  fun `updated task stays solved but not failed`() {
    localCourse.task1.status = CheckStatus.Solved
    localCourse.task2.status = CheckStatus.Failed

    updateCourse {
      task1.descriptionText = "New Description"
      task2.descriptionText = "New Description"
    }

    assertEquals(CheckStatus.Solved, localCourse.task1.status)
    assertEquals(CheckStatus.Unchecked, localCourse.task2.status)
  }

  @Test
  fun `nothing to update`() {
    updateCourse(toRemoteCourse { }, isShouldBeUpdated = false)
  }

  @Test
  fun `tasks are not updated when the server has other tasks in their place`() {
    updateCourse(isShouldBeUpdated = false) {
      for (task in listOf(task1, task2)) {
        task.id += 100
        task.descriptionText = "New Description"
        task.mainFile.textContents = "fun taskMod() {}"
      }
    }

    assertEquals(listOf(1, 2, 3), localCourse.taskList.map { it.id })
    assertEquals("Old Description", localCourse.task1.descriptionText)
    assertTaskFolder {
      file("Task.kt", "fun task() {}")
      file("NonEdit.kt", "val p = 41")
      file("Tests1.kt", "fun test1() {}")
    }
  }

  @Test
  fun `current task is removed from the end`() {
    next()
    next() // move to the third task and remove it in update
    doTestRemoveLastTask()
  }

  @Test
  fun `non-current task is removed from the end`() {
    next() // move to the second task and remove the third one in update
    doTestRemoveLastTask()
  }

  private fun doTestRemoveLastTask() {
    updateCourse {
      lessons[0].removeTask(task3)
    }

    assertEquals(2, localCourse.taskList.size)
    // in all scenarios, the current task is the second
    assertEquals(localCourse.task2, currentTask)

    fileTree {
      dir("lesson1") {
        dir("task") {
          file("Task.kt")
          file("Tests2.kt")
          file("NonEdit.kt")
        }
        dir("task1") {
          file("task.html")
          file("task-info.yaml")
          file("task-remote-info.yaml")
        }
        dir("task2") {
          file("task.html")
          file("task-info.yaml")
          file("task-remote-info.yaml")
        }
        file("lesson-info.yaml")
        file("lesson-remote-info.yaml")
      }
      file("build.gradle")
      file("settings.gradle")
      file("course-info.yaml")
      file("course-remote-info.yaml")
    }.assertEquals(LightPlatformTestCase.getSourceRoot(), myFixture)
  }

  override fun initiateLocalCourse() {
    localCourse = courseWithFiles(
      language = FakeGradleBasedLanguage,
      courseProducer = ::HyperskillCourse,
      createYamlConfigs = true,
      id = 1234 // to ensure that course-remote-info.yaml is created
    ) {
      frameworkLesson("lesson1", isTemplateBased = false, id = 4321) {
        eduTask("task1", stepId = 1, taskDescription = "Old Description", taskDescriptionFormat = DescriptionFormat.HTML) {
          taskFile("Task.kt", "fun task() {}", visible = true, editable = true)
          taskFile("NonEdit.kt", "val p = 41", visible = true, editable = false)
          taskFile("Tests1.kt", "fun test1() {}", visible = false, editable = false)
        }
        eduTask("task2", stepId = 2, taskDescription = "Old Description", taskDescriptionFormat = DescriptionFormat.HTML) {
          taskFile("Task.kt", "fun task() {solution2}", visible = true, editable = true)
          taskFile("NonEdit.kt", "val p = 42", visible = true, editable = false)
          taskFile("Tests2.kt", "fun test2() {}", visible = false, editable = false)
        }
        eduTask("task3", stepId = 3, taskDescription = "Old Description", taskDescriptionFormat = DescriptionFormat.HTML) {
          taskFile("Task.kt", "fun task() {solution3}", visible = true, editable = true)
          taskFile("NonEdit.kt", "val p = 43", visible = true, editable = false)
          taskFile("Tests3.kt", "fun test3() {}", visible = false, editable = false)
        }
      }
    } as HyperskillCourse
    localCourse.hyperskillProject = HyperskillProject().apply {
      title = localCourse.name
      description = localCourse.description
    }
    localCourse.stages = listOf(HyperskillStage(1, "", 1, true), HyperskillStage(2, "", 2), HyperskillStage(3, "", 3))

    // Cache test files for all tasks in framework lessons to enable proper test file recreation during navigation
    // This is normally done when loading task data from API, but tests don't make API calls
    cacheFrameworkLessonTestFiles(localCourse)
  }

  private fun findFileOrNull(path: String) = LightPlatformTestCase.getSourceRoot().findFileByRelativePath(path)

  private fun assertTaskFolder(treeBuilder: FileTreeBuilder.() -> Unit) = runInEdtAndWait {
    fileTree {
      dir("lesson1") {
        dir("task") {
          treeBuilder()
        }
        dir("task1") {
          file("task.html")
          file("task-info.yaml")
          file("task-remote-info.yaml")
        }
        dir("task2") {
          file("task.html")
          file("task-info.yaml")
          file("task-remote-info.yaml")
        }
        dir("task3") {
          file("task.html")
          file("task-info.yaml")
          file("task-remote-info.yaml")
        }
        file("lesson-info.yaml")
        file("lesson-remote-info.yaml")
      }
      file("build.gradle")
      file("settings.gradle")
      file("course-info.yaml")
      file("course-remote-info.yaml")
    }.assertEquals(LightPlatformTestCase.getSourceRoot(), myFixture)
  }

  private fun assertTaskFolderWithoutCourseFolder(treeBuilder: FileTreeBuilder.() -> Unit) = runInEdtAndWait {
    fileTree(treeBuilder).assertEquals(LightPlatformTestCase.getSourceRoot().findFileByRelativePath("lesson1/task")!!, myFixture)
  }

  private fun openTaskInEditor() = runInEdtAndWait {
    withVirtualFileListener(localCourse) {
      currentTask.openTaskFileInEditor("Task.kt")
    }
  }

  private fun typeText(path: String = "Task.kt", newText: String = "/*comment*/") = runInEdtAndWait {
    withVirtualFileListener(localCourse) {
      currentTask.openTaskFileInEditor(path)
      myFixture.type(newText)
    }
  }

  private fun next() = runInEdtAndWait {
    currentTask.status = CheckStatus.Solved // for Hyperskill to allow moving forward
    openTaskInEditor()
    withVirtualFileListener(localCourse) {
      testAction(NextTaskAction.ACTION_ID)
    }
  }

  private fun previous() = runInEdtAndWait {
    withVirtualFileListener(localCourse) {
      testAction(PreviousTaskAction.ACTION_ID)
    }
  }

  fun updateCourse(isShouldBeUpdated: Boolean = true, courseChanger: HyperskillCourse.() -> Unit) = withVirtualFileListener(localCourse) {
    updateCourse(toRemoteCourse {
      courseChanger()
      val updateDate = Date(MINUTES.toMillis(2))
      lessons[0].taskList.forEach { it.updateDate = updateDate }
    }, isShouldBeUpdated = isShouldBeUpdated)
  }

  private val HyperskillCourse.taskList: List<Task> get() = lessons[0].taskList
  private val frameworkLesson: FrameworkLesson get() = localCourse.lessons[0] as FrameworkLesson
  private val currentTask: Task get() = frameworkLesson.currentTask()!!

  private val HyperskillCourse.task1: Task get() = lessons[0].taskList[0]
  private val HyperskillCourse.task2: Task get() = lessons[0].taskList[1]
  private val HyperskillCourse.task3: Task get() = lessons[0].taskList[2]
  private val Task.mainFile: TaskFile get() = taskFiles["Task.kt"]!!
  private val Task.nonEditFile: TaskFile get() = taskFiles["NonEdit.kt"]!!
  private val Task.testsFile: TaskFile get() = taskFiles["Tests1.kt"] ?: taskFiles["Tests2.kt"] ?: taskFiles["Tests3.kt"]!!
  private var TaskFile.textContents: String
    get() = (contents as TextualContents).text
    set(value) {
      contents = InMemoryTextualContents(value)
    }
}