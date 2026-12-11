package org.hyperskill.academy.coursecreator

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project

object CCUtils {
  const val GENERATED_FILES_FOLDER = ".coursecreator"
  private const val IS_LOCAL_COURSE: String = "Hyperskill.IsLocalCourse"

  var Project.isLocalCourse: Boolean
    get() = PropertiesComponent.getInstance(this).getBoolean(IS_LOCAL_COURSE)
    set(value) = PropertiesComponent.getInstance(this).setValue(IS_LOCAL_COURSE, value)
}
