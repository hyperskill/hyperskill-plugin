package org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI

import com.intellij.openapi.diagnostic.logger
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillProject
import org.hyperskill.academy.learning.onError
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillTrack

/**
 * The courses of Hyperskill the course dialog lists, see [HyperskillPlatformProvider].
 * They are read from the server each time the dialog loads its courses: the public courses and the projects of each
 */
object HyperskillCatalog {
  private val LOG = logger<HyperskillCatalog>()

  /**
   * The public courses whose language the plugin knows, the most popular first. `null` if they can't be loaded
   *
   * @param projectsNeedPremium see [isFreeAccount]
   */
  fun loadCourses(projectsNeedPremium: Boolean): List<HyperskillTrackCourse>? {
    val connector = HyperskillConnector.getInstance()
    val tracks = connector.getTracks().onError {
      LOG.warn("Failed to load the courses of Hyperskill: $it")
      return null
    }
    val projects = connector.getProjects(tracks.flatMap { it.projects }.distinct()).onError {
      LOG.warn("Failed to load the projects of the courses of Hyperskill: $it")
      return null
    }.associateBy { it.id }

    return tracks.mapNotNull { track -> courseOf(track, track.projects.mapNotNull { projects[it] }, projectsNeedPremium) }
  }

  /** The course the learner selected, which isn't necessarily a public one. `null` if it can't be loaded or started */
  fun loadCourse(trackId: Int, projectsNeedPremium: Boolean): HyperskillTrackCourse? {
    val connector = HyperskillConnector.getInstance()
    val track = connector.getTrack(trackId).onError {
      LOG.warn("Failed to load the selected course $trackId: $it")
      return null
    }
    val projects = connector.getProjects(track.projects).onError {
      LOG.warn("Failed to load the projects of the selected course $trackId: $it")
      return null
    }
    val course = courseOf(track, projects, projectsNeedPremium)
    if (course == null) {
      LOG.warn("The language of the selected course $trackId is unknown: its projects are in ${projects.map { it.language }.distinct()}")
    }
    return course
  }

  /**
   * Whether the learner can't choose a project: the server rejects that for a free account.
   * If the subscription can't be read, the learner is let choose, and the server has the last word, see [HyperskillCourseChoice]
   */
  fun isFreeAccount(): Boolean {
    val subscription = HyperskillConnector.getInstance().getCurrentSubscription().onError {
      LOG.warn("Failed to load the subscription: $it")
      return false
    }
    // A learner without a subscription has the free one
    return subscription == null || subscription.isFree
  }

  /**
   * `null` if the language of the course can't be told: there is nothing to start then.
   * About a fifth of the public courses are such, e.g. those about math or with no projects yet
   */
  private fun courseOf(track: HyperskillTrack, projects: List<HyperskillProject>, projectsNeedPremium: Boolean): HyperskillTrackCourse? {
    val language = HyperskillTrackCourse.languageOfProjects(projects) ?: return null
    val projectsForIde = projects.filter { it.useIde && HyperskillTrackCourse.isKnownLanguage(it.language) }
    return HyperskillTrackCourse(track, language, projectsForIde, projectsNeedPremium)
  }
}
