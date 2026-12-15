package org.hyperskill.academy.learning.newproject.ui.coursePanel

import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.util.io.toNioPathOrNull
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.ext.configurator
import org.hyperskill.academy.learning.newproject.CourseMetadataProcessor
import org.hyperskill.academy.learning.newproject.CourseProjectState
import org.hyperskill.academy.learning.newproject.coursesStorage.CoursesStorage
import org.hyperskill.academy.platform.OpenProjectTaskCompat

fun Course.openCourse(openCourseMetadata: Map<String, String>) {
  val coursesStorage = CoursesStorage.getInstance()
  val coursePath = coursesStorage.getCoursePath(this)?.toNioPathOrNull() ?: return
  val generator = configurator?.courseBuilder?.getCourseProjectGenerator(this) ?: return

  val pathToOpen = generator.setUpProjectLocation(coursePath)
  val beforeInitHandler = generator.beforeInitHandler(coursePath)
  val openProjectTask = OpenProjectTaskCompat.buildForOpen(
    forceOpenInNewFrame = true,
    isNewProject = false,
    isProjectCreatedWithWizard = false,
    runConfigurators = false,
    projectName = course.name,
    projectToClose = null,
    beforeInit = { beforeInitHandler.callback(it) },
    preparedToOpen = null
  )
  val project = ProjectUtil.openProject(pathToOpen, openProjectTask)

  if (project != null) {
    CourseMetadataProcessor.applyProcessors(project, this, openCourseMetadata, CourseProjectState.OPENED_PROJECT)
    ProjectUtil.focusProjectWindow(project, true)
  }
}
