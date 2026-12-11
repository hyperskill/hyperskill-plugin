package org.hyperskill.academy.cpp

import com.jetbrains.cmake.completion.CMakeRecognizedCPPLanguageStandard

fun getLanguageVersions(): List<String> = CMakeRecognizedCPPLanguageStandard.values().map { it.standard }
