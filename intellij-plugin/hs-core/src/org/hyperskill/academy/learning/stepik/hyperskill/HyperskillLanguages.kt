package org.hyperskill.academy.learning.stepik.hyperskill

import org.hyperskill.academy.learning.capitalize
import org.hyperskill.academy.learning.courseFormat.EduFormatNames


enum class HyperskillLanguages(private val id: String, private val languageName: String) {
  GO(EduFormatNames.GO, "go"),
  JAVASCRIPT(EduFormatNames.JAVASCRIPT, "javascript"),
  JAVA(EduFormatNames.JAVA, "java11") {
    override val languageVersion: String = "11"
    override val requestLanguage: String = "java"
  },
  KOTLIN(EduFormatNames.KOTLIN, "kotlin"),
  PYTHON(EduFormatNames.PYTHON, "python3") {
    override val requestLanguage: String = "python"
    override val languageVersion: String = "3.10"
  },
  SCALA(EduFormatNames.SCALA, "scala"),
  SCALA3(EduFormatNames.SCALA, "scala3"),
  SHELL(EduFormatNames.SHELL, "shell"),
  CPP(EduFormatNames.CPP, "cpp") {
    // Projects come with `cpp`, while requests to open a step come with `c++`
    override val requestLanguageAliases: List<String> = listOf("c++")
  },
  CSHARP(EduFormatNames.CSHARP, "unity"),
  SQL(EduFormatNames.SQL, "sql"),

  // last three needed for tests
  PLAINTEXT("TEXT", "TEXT"),

  @Suppress("unused")
  FAKE_GRADLE_BASE("FakeGradleBasedLanguage", "FakeGradleBasedLanguage"),
  UNSUPPORTED("Unsupported", "Unsupported");

  /**
   * @see [org.hyperskill.academy.learning.courseFormat.Course.languageVersion]
   */
  open val languageVersion: String? = null

  /**
   * Request language is language plugin received from JBA in requests
   * @see [org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenStepRequest]
   */
  open val requestLanguage: String = languageName

  /**
   * Other names of [requestLanguage] JBA uses in requests
   */
  open val requestLanguageAliases: List<String> = emptyList()

  override fun toString(): String = id.lowercase().capitalize() + if (languageVersion != null) " $languageVersion" else ""

  companion object {
    fun getLanguageIdAndVersion(hyperskillLanguage: String): Pair<String, String?>? {
      val language = values().find { it.requestLanguage == hyperskillLanguage || hyperskillLanguage in it.requestLanguageAliases }
                     ?: return null
      return Pair(language.id, language.languageVersion)
    }

    fun getRequestLanguage(languageId: String): String? {
      return getHyperskillLanguage(languageId)?.requestLanguage
    }

    fun getLanguageName(languageId: String): String? {
      return getHyperskillLanguage(languageId)?.languageName
    }

    fun getHyperskillLanguage(languageId: String): HyperskillLanguages? {
      return values().find { it.id == languageId }
    }
  }
}