package org.hyperskill.academy.coursecreator.actions.studyItem

import com.intellij.openapi.util.UserDataHolderBase
import org.hyperskill.academy.learning.courseFormat.StudyItem
import org.jetbrains.annotations.Nls
import org.jetbrains.annotations.NonNls
import javax.swing.Icon

class NewStudyItemInfo(
  @param:NonNls val name: String,
  val index: Int
) : UserDataHolderBase()

data class StudyItemVariant(
  @param:Nls(capitalization = Nls.Capitalization.Title)
  val type: String,
  @param:Nls(capitalization = Nls.Capitalization.Sentence)
  val description: String,
  val icon: Icon,
  val producer: () -> StudyItem
)
