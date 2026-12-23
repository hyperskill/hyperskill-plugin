package org.hyperskill.academy.learning.stepik.hyperskill.update

import org.hyperskill.academy.learning.FileTreeBuilder
import org.hyperskill.academy.learning.configurators.FakeGradleBasedLanguage
import org.hyperskill.academy.learning.courseFormat.EduFile
import org.hyperskill.academy.learning.courseFormat.TaskFile
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillProject
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillStage
import org.hyperskill.academy.learning.fileTree
import org.hyperskill.academy.learning.update.UpdateTestBase
import org.junit.Test

class HyperskillCourseUpdateTest : UpdateTestBase() {

  @Test
  fun `test nothing to update`() {
    initiateLocalCourse()

    val remoteCourse = toRemoteCourse { }

    updateCourse(remoteCourse, isShouldBeUpdated = false)

    assertCourseFiles {
      file("build.gradle")
      file("settings.gradle")
    }
  }

  @Test
  fun `test course name updated`() {
    initiateLocalCourse()

    val newCourseName = "Updated Course Name"
    val remoteCourse = toRemoteCourse {
      name = newCourseName
      hyperskillProject!!.title = newCourseName
    }

    updateCourse(remoteCourse)

    assertEquals("Course name hasn't been updated", newCourseName, localCourse.name)
    assertEquals("Hyperskill project title hasn't been updated", newCourseName, localCourse.hyperskillProject!!.title)
  }

  @Test
  fun `test additional file added`() {
    initiateLocalCourse()

    val remoteCourse = toRemoteCourse {
      additionalFiles += TaskFile("newFile.txt", "New file content")
      additionalFiles = additionalFiles.map { EduFile(it.name, it.contents) }
    }

    updateCourse(remoteCourse)

    assertEquals("Additional file hasn't been added", 3, localCourse.additionalFiles.size)

    assertCourseFiles {
      file("build.gradle")
      file("settings.gradle")
      file("newFile.txt", "New file content")
    }
  }

  @Test
  fun `test additional file deleted`() {
    initiateLocalCourse()

    val remoteCourse = toRemoteCourse {
      additionalFiles = additionalFiles.filter { it.name != "settings.gradle" }
    }

    updateCourse(remoteCourse)

    assertEquals("Additional file hasn't been deleted", listOf("build.gradle"), localCourse.additionalFiles.map { it.name })

    assertCourseFiles {
      file("build.gradle")
    }
  }

  @Test
  fun `test additional files stay when the server hasn't given them`() {
    initiateLocalCourse()

    val newCourseName = "Updated Course Name"
    val remoteCourse = toRemoteCourse {
      name = newCourseName
      hyperskillProject!!.title = newCourseName
      additionalFiles = emptyList()
    }

    updateCourse(remoteCourse)

    assertEquals("The rest is updated", newCourseName, localCourse.name)
    assertEquals(listOf("build.gradle", "settings.gradle"), localCourse.additionalFiles.map { it.name })

    assertCourseFiles {
      file("build.gradle")
      file("settings.gradle")
    }
  }

  @Test
  fun `test additional file updated`() {
    initiateLocalCourse()

    val updatedBuildGradleText = "updated content"
    val remoteCourse = toRemoteCourse {
      additionalFiles = listOf(
        TaskFile("build.gradle", updatedBuildGradleText),
        TaskFile("settings.gradle", "")
      ).map { EduFile(it.name, it.contents) }
    }
    updateCourse(remoteCourse)

    assertEquals(
      "Additional file hasn't been updated",
      updatedBuildGradleText,
      localCourse.additionalFiles[0].contents.textualRepresentation
    )

    assertCourseFiles {
      file("build.gradle", updatedBuildGradleText)
      file("settings.gradle")
    }
  }

  @Test
  fun `test additional file not updated`() {
    initiateLocalCourse()

    val buildGradleText = localCourse.additionalFiles[0].contents.textualRepresentation
    val remoteCourse = toRemoteCourse {
      additionalFiles = listOf(
        TaskFile("build.gradle", buildGradleText),
        TaskFile("settings.gradle", ""),
      ).map { EduFile(it.name, it.contents) }
    }

    updateCourse(remoteCourse, false)

    assertEquals("Additional file has been updated", buildGradleText, localCourse.additionalFiles[0].contents.textualRepresentation)

    assertCourseFiles {
      file("build.gradle", buildGradleText)
      file("settings.gradle")
    }
  }

  @Test
  fun `test hyperskill stages updated`() {
    initiateLocalCourse()

    val updatedStageTitle = "Updated Stage Title"
    val remoteCourse = toRemoteCourse {
      stages[0].title = updatedStageTitle
    }

    updateCourse(remoteCourse)

    assertEquals("Stage title hasn't been updated", updatedStageTitle, localCourse.stages[0].title)

    assertCourseFiles {
      file("build.gradle")
      file("settings.gradle")
    }
  }

  @Test
  fun `test hyperskill project updated`() {
    initiateLocalCourse()

    val newId = 2
    val newTitle = "Hyperskill Project Updated"
    val newDescription = "Updated project description"
    val remoteCourse = toRemoteCourse {
      hyperskillProject = HyperskillProject().apply {
        id = newId
        title = newTitle
        description = newDescription
      }
    }

    updateCourse(remoteCourse)

    val hyperskillProject = localCourse.hyperskillProject ?: error("Hyperskill project is null")
    assertEquals("Hyperskill project ID hasn't been updated", newId, hyperskillProject.id)
    assertEquals("Course ID hasn't been updated", newId, localCourse.id)
    assertEquals("Hyperskill project hasn't been updated", newTitle, hyperskillProject.title)
    assertEquals("Course name hasn't been updated", newTitle, localCourse.name)
    assertEquals("Hyperskill project hasn't been updated", newDescription, hyperskillProject.description)

    assertCourseFiles {
      file("build.gradle")
      file("settings.gradle")
    }
  }

  private fun assertCourseFiles(additionalFiles: FileTreeBuilder.() -> Unit) {
    fileTree {
      dir("lesson1") {
        dir("task") {
          dir("src") {
            file("Task.kt")
            file("Baz.kt")
          }
          dir("test") {
            file("Tests.kt")
          }
        }
        dir("task1") {
          file("task.html")
        }
      }
      additionalFiles()
    }.assertEquals(rootDir)
  }

  override fun initiateLocalCourse() {
    localCourse = courseWithFiles(
      id = 1,
      name = "Hyperskill Project",
      language = FakeGradleBasedLanguage,
      courseProducer = ::HyperskillCourse
    ) {
      frameworkLesson("lesson1", id = 1) {
        eduTask("task1", stepId = 1) {
          taskFile("src/Task.kt")
          taskFile("src/Baz.kt")
          taskFile("test/Tests.kt")
        }
      }
      additionalFile("build.gradle", "apply plugin: \"java\"")
      additionalFile("settings.gradle")
    } as HyperskillCourse
    localCourse.hyperskillProject = HyperskillProject().apply {
      title = "Hyperskill Project"
      description = "Project Description"
    }
    localCourse.stages = listOf(HyperskillStage(1, "", 1))
  }
}
