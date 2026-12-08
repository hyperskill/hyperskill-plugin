package org.hyperskill.academy.learning.format.yaml

import com.intellij.openapi.application.runWriteAction
import com.intellij.util.ui.UIUtil
import com.jetbrains.rd.util.first
import org.hyperskill.academy.coursecreator.yaml.createConfigFiles
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.StudyTaskManager
import org.hyperskill.academy.learning.courseFormat.ext.getVirtualFile
import org.hyperskill.academy.learning.yaml.YamlDeepLoader
import org.junit.Test

class LearnerYamlLoadingTest : EduTestCase() {

  @Test
  fun `test non-existing files removed from config`() {
    val removedFileName = "file2.txt"
    courseWithFiles {
      lesson {
        eduTask {
          taskFile("file1.txt")
          taskFile(removedFileName)
        }
      }
    }

    createConfigFiles(project)
    runWriteAction {
      findFileInTask(0, 0, removedFileName).delete(this)
    }
    loadFromYaml()
    assertEquals(1, findTask(0, 0).taskFiles.size)
  }

  //see EDU-2794
  @Test
  fun `test files not removed from framework lesson next tasks`() {
    courseWithFiles {
      frameworkLesson {
        eduTask {
          taskFile("file1.txt")
        }
        eduTask {
          taskFile("file1.txt")
          taskFile("file2.txt")
        }
      }
    }

    createConfigFiles(project)
    loadFromYaml()
    assertEquals(2, findTask(0, 1).taskFiles.size)
  }

  @Test
  fun `test editable file`() {
    courseWithFiles {
      lesson {
        eduTask {
          taskFile("file1.txt")
        }
      }
    }
    createConfigFiles(project)

    loadFromYaml()
    val task = findTask(0, 0)
    UIUtil.dispatchAllInvocationEvents()
    val taskFileVF = task.taskFiles.first().value.getVirtualFile(project)!!
    val course = StudyTaskManager.getInstance(project).course!!
    assertTrue(course.isEditableFile(taskFileVF.path))
  }

  @Test
  fun `test non editable file`() {
    val nonEditableFileName = "non-editable-file.txt"
    courseWithFiles {
      lesson {
        eduTask {
          taskFile("file1.txt")
          taskFile(nonEditableFileName, editable = false)
        }
      }
    }
    createConfigFiles(project)

    loadFromYaml()
    val task = findTask(0, 0)
    UIUtil.dispatchAllInvocationEvents()
    val taskFileVF = task.taskFiles[nonEditableFileName]!!.getVirtualFile(project)!!
    val course = StudyTaskManager.getInstance(project).course!!
    assertFalse(course.isEditableFile(taskFileVF.path))
  }

  @Test
  fun `test hidden task file stays hidden after saving yaml`() {
    val hiddenFileName = "test/test.txt"
    courseWithFiles {
      lesson {
        eduTask {
          taskFile("file1.txt")
          taskFile(hiddenFileName, visible = false)
        }
      }
    }
    createConfigFiles(project)

    loadFromYaml()
    assertFalse(findTask(0, 0).taskFiles[hiddenFileName]!!.isVisible)

    // the second round trip writes the YAML from the loaded course
    createConfigFiles(project)
    loadFromYaml()
    assertFalse(findTask(0, 0).taskFiles[hiddenFileName]!!.isVisible)
    assertTrue(findTask(0, 0).taskFiles["file1.txt"]!!.isVisible)
  }

  @Test
  fun `test course with empty summary loads after saving yaml`() {
    courseWithFiles(description = "") {
      lesson {
        eduTask {
          taskFile("file1.txt")
        }
      }
    }
    createConfigFiles(project)

    val loadedCourse = YamlDeepLoader.loadCourse(project)
    assertNotNull("course with an empty summary is not loaded", loadedCourse)
    assertEquals("", loadedCourse!!.description)
  }

  private fun loadFromYaml() {
    val loadedCourse = YamlDeepLoader.loadCourse(project)
    StudyTaskManager.getInstance(project).course = loadedCourse
  }
}