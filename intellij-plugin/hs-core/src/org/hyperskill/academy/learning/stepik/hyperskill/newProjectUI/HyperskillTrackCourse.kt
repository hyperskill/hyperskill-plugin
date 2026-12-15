package org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI

import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillProject
import org.hyperskill.academy.learning.stepik.hyperskill.HyperskillLanguages
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillTrack

/**
 * A course of Hyperskill as an entry of the course dialog: the one the learner selected without a project, or one of the
 * catalog, see [HyperskillCatalog].
 *
 * It has no IDE project of its own. **Start** saves the choice of a course from the catalog, see [HyperskillCourseChoice],
 * then opens what the learner's study plan offers next, see [HyperskillTrackStart]: a topic opens in the
 * `<Language> Problems` IDE project, as **Solve in IDE** on the website opens it.
 *
 * @param hyperskillLanguage the language of the course's projects as Hyperskill names it, e.g. `python`,
 * see [languageOfProjects]. A course has no language of its own
 * @param projects the projects of the course the IDE can open, in the order of the course
 * @param projectsNeedPremium whether the learner's account is a free one, which can't choose a project
 * @param isSelected whether this is the course the learner has selected on Hyperskill
 */
class HyperskillTrackCourse(
  track: HyperskillTrack,
  val hyperskillLanguage: String,
  val projects: List<HyperskillProject> = emptyList(),
  val projectsNeedPremium: Boolean = false,
  @Volatile var isSelected: Boolean = false
) : Course() {

  /** The project the learner has picked in the course dialog; `null` to learn the course's topics only */
  @Volatile
  var chosenProject: HyperskillProject? = null

  /**
   * The JetBrains IDE the course opens in, when this one can't open it even with plugins: the dialog offers to get it.
   * `null` for a course this IDE can open
   */
  @Volatile
  var otherIde: JetBrainsIde? = null

  init {
    id = track.id
    name = track.title
    description = track.description
    val (languageId, languageVersion) = HyperskillLanguages.getLanguageIdAndVersion(hyperskillLanguage)
                                        ?: error("Unsupported language of a Hyperskill course: $hyperskillLanguage")
    this.languageId = languageId
    this.languageVersion = languageVersion
  }

  /** The configurators of Hyperskill courses give the logo and tell whether the IDE supports the language */
  override val itemType: String = HYPERSKILL

  companion object {
    /**
     * The language most of [projects] are written in, as Hyperskill names it.
     * Projects in a language the plugin doesn't know are left out; `null` if no project is left
     */
    fun languageOfProjects(projects: List<HyperskillProject>): String? {
      return projects.map { it.language }
        .filter { isKnownLanguage(it) }
        .groupingBy { it }
        .eachCount()
        .maxByOrNull { it.value }
        ?.key
    }

    fun isKnownLanguage(hyperskillLanguage: String): Boolean = HyperskillLanguages.getLanguageIdAndVersion(hyperskillLanguage) != null

    private val LANGUAGE_NAMES = mapOf(
      "java" to "Java",
      "kotlin" to "Kotlin",
      "scala" to "Scala",
      "scala3" to "Scala",
      "python" to "Python",
      "javascript" to "JavaScript",
      "go" to "Go",
      "shell" to "Shell Script",
      "cpp" to "C/C++",
      "c++" to "C/C++",
      "unity" to "C#",
      "sql" to "SQL"
    )
  }

  /**
   * The name of the course's language for the language filter and the card, as the IDE names it when it supports it.
   * It is used when the IDE knows neither the language nor its plugins, e.g. C++ in IntelliJ IDEA: the filter would hide
   * a course without a language name
   */
  val languageName: String?
    get() = LANGUAGE_NAMES[hyperskillLanguage]
}
