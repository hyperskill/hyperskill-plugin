package org.hyperskill.academy.cpp

import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.jetbrains.cmake.CMakeLanguage
import com.jetbrains.cmake.completion.CMakeRecognizedCPPLanguageStandard
import com.jetbrains.cmake.psi.CMakeCommand

fun PsiFile.findCMakeCommand(commandName: String): CMakeCommand? {
  assert(language == CMakeLanguage.INSTANCE) { "Use this method only for CMake files!" }
  return PsiTreeUtil.findChildrenOfType(this, CMakeCommand::class.java)
    .firstOrNull { it.name.equals(commandName, true) }
}

fun getLanguageVersions(): List<String> = CMakeRecognizedCPPLanguageStandard.values().map { it.standard }
