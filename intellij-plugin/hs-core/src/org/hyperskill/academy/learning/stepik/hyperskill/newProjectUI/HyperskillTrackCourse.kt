package org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI

import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillProject
import org.hyperskill.academy.learning.stepik.hyperskill.HyperskillLanguages
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillTrack

/**
 * The course the learner selected on Hyperskill without a project, as an entry of the course dialog.
 *
 * It has no IDE project of its own. **Start** opens what the learner's study plan offers next, see [HyperskillTrackStart]:
 * a topic opens in the `<Language> Problems` IDE project, as **Solve in IDE** on the website opens it.
 *
 * @param hyperskillLanguage the language of the course's projects as Hyperskill names it, e.g. `python`,
 * see [languageOfProjects]. A course has no language of its own
 */
class HyperskillTrackCourse(track: HyperskillTrack, val hyperskillLanguage: String) : Course() {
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
    /** How many projects of a course are enough to tell its language */
    const val PROJECTS_TO_TELL_LANGUAGE: Int = 20

    /**
     * The language most of [projects] are written in, as Hyperskill names it.
     * Projects in a language the plugin doesn't know are left out; `null` if no project is left
     */
    fun languageOfProjects(projects: List<HyperskillProject>): String? {
      return projects.map { it.language }
        .filter { HyperskillLanguages.getLanguageIdAndVersion(it) != null }
        .groupingBy { it }
        .eachCount()
        .maxByOrNull { it.value }
        ?.key
    }
  }
}
