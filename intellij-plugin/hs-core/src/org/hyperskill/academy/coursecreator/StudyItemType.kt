package org.hyperskill.academy.coursecreator

import org.hyperskill.academy.coursecreator.StudyItemType.*
import org.hyperskill.academy.learning.messages.EduCoreBundle.message
import org.jetbrains.annotations.Nls

enum class StudyItemType {
  COURSE_TYPE,
  SECTION_TYPE,
  LESSON_TYPE,
  TASK_TYPE;
}

val StudyItemType.presentableName: String
  @Nls
  get() = when (this) {
    COURSE_TYPE -> message("item.course")
    SECTION_TYPE -> message("item.section")
    LESSON_TYPE -> message("item.lesson")
    TASK_TYPE -> message("item.task")
  }


val StudyItemType.presentableTitleName: String
  @Nls(capitalization = Nls.Capitalization.Title)
  get() = when (this) {
    COURSE_TYPE -> message("item.course.title")
    SECTION_TYPE -> message("item.section.title")
    LESSON_TYPE -> message("item.lesson.title")
    TASK_TYPE -> message("item.task.title")
  }

val StudyItemType.moveItemMessage: String
  @Nls(capitalization = Nls.Capitalization.Title)
  get() = when (this) {
    COURSE_TYPE -> message("dialog.title.move.course")
    SECTION_TYPE -> message("dialog.title.move.section")
    LESSON_TYPE -> message("dialog.title.move.lesson")
    TASK_TYPE -> message("dialog.title.move.task")
  }

