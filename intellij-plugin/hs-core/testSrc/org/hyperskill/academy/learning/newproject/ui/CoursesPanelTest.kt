package org.hyperskill.academy.learning.newproject.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.fileTypes.PlainTextLanguage
import com.intellij.testFramework.LoggedErrorProcessor
import com.intellij.util.ui.UIUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.configuration.PlainTextConfigurator
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.DEFAULT_ENVIRONMENT
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.newproject.ui.coursePanel.groups.CoursesGroup
import org.hyperskill.academy.learning.newproject.ui.coursePanel.groups.CoursesListPanel
import org.hyperskill.academy.learning.registerConfigurator
import org.junit.Test
import javax.swing.Icon
import javax.swing.JLabel

class CoursesPanelTest : EduTestCase() {

  /**
   * The icons of another plugin may be out of reach in some version of the IDE, as those of Database Tools are since 2026.2.
   * One course with such a logo left the dialog with the loading icon forever
   */
  @Test
  fun `test course whose logo can't be loaded is listed without it`() {
    registerConfigurator<NoLogoConfigurator>(PlainTextLanguage.INSTANCE, courseType = HYPERSKILL, environment = NO_LOGO)
    val panel = TestCoursesPanel(listOf(course("First"), course("Second", environment = NO_LOGO), course("Third")), testRootDisposable)

    val error = LoggedErrorProcessor.executeAndReturnLoggedError { panel.loadAndShow() }

    assertInstanceOf(error, NoClassDefFoundError::class.java)
    assertTrue(panel.isContentShown)
    assertEquals(listOf("First" to true, "Second" to false, "Third" to true), panel.cards.map { it.course.name to it.hasLogo })
  }

  @Test
  fun `test loading icon is hidden even if the list can't be filled`() {
    val panel = object : TestCoursesPanel(listOf(course("First")), testRootDisposable) {
      override fun createCoursesListPanel(): CoursesListPanel = object : CoursesListWithResetFilters() {
        override fun createCardForNewCourse(course: Course): CourseCardComponent = error("No card for ${course.name}")
      }
    }

    assertThrows(IllegalStateException::class.java, "No card for First") { panel.loadAndShow() }

    assertTrue(panel.isContentShown)
  }

  private fun course(name: String, environment: String = DEFAULT_ENVIRONMENT): Course = HyperskillCourse().apply {
    this.name = name
    this.environment = environment
    languageId = PlainTextLanguage.INSTANCE.id
  }

  /** The logo is on the left of the card */
  private val CourseCardComponent.hasLogo: Boolean get() = (components.first() as JLabel).icon != null

  private open class TestCoursesPanel(courses: List<Course>, disposable: Disposable) :
    CoursesPanel(TestProvider(courses), CoroutineScope(Dispatchers.Default), disposable) {

    val cards: List<CourseCardComponent> get() = UIUtil.findComponentsOfType(this, CourseCardComponent::class.java)

    /** The panel with the list is the first one, see [CoursesPanel] */
    val isContentShown: Boolean get() = components.map { it.isVisible } == listOf(true, false, false)

    fun loadAndShow() {
      runBlocking { loadCourses() }
      onTabSelection()
    }
  }

  private class TestProvider(private val courses: List<Course>) : CoursesPlatformProvider() {
    override val name: String = "Test"
    override val icon: Icon? = null

    override fun createPanel(scope: CoroutineScope, disposable: Disposable): CoursesPanel = error("Not used")

    override suspend fun doLoadCourses(): List<CoursesGroup> = CoursesGroup.fromCourses(courses)
  }

  class NoLogoConfigurator : PlainTextConfigurator() {
    override val logo: Icon get() = throw NoClassDefFoundError("icons/SomeIcons")
  }

  companion object {
    private const val NO_LOGO = "NoLogo"
  }
}
