package org.hyperskill.academy.cpp.radler.checker

import com.intellij.clion.radler.core.symbols.RadMainPsiElement
import com.intellij.psi.PsiElement
import org.hyperskill.academy.cpp.checker.CppRunConfigurationHelper

class RadlerCppRunConfigurationHelper : CppRunConfigurationHelper {
  override fun prepareEntryPointForRunConfiguration(entryPoint: PsiElement): PsiElement {
    val file = entryPoint.containingFile
    return RadMainPsiElement(file.project, file.viewProvider.virtualFile, entryPoint.textRange)
  }
}
