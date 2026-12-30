@file:Suppress("unused")

package org.hyperskill.academy.learning.stepik.hyperskill.api

import com.fasterxml.jackson.annotation.JsonFormat
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.application.ApplicationNamesInfo
import com.intellij.openapi.project.Project
import com.intellij.util.xmlb.annotations.Transient
import org.hyperskill.academy.learning.AdditionalFilesUtils
import org.hyperskill.academy.learning.EduNames
import org.hyperskill.academy.learning.authUtils.OAuthAccount
import org.hyperskill.academy.learning.courseFormat.EduFile
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.CHECK_PROFILE
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.TOPICS
import org.hyperskill.academy.learning.courseFormat.UserInfo
import org.hyperskill.academy.learning.courseFormat.ext.configurator
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillProject
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillStage
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillTopic
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.pluginVersion
import org.hyperskill.academy.learning.stepik.PyCharmStepOptions
import org.hyperskill.academy.learning.stepik.StepSource
import org.hyperskill.academy.learning.stepik.api.FILES
import org.hyperskill.academy.learning.stepik.api.REPLY
import org.hyperskill.academy.learning.stepik.api.STEPS
import org.jetbrains.annotations.TestOnly
import java.util.*

const val ACTION = "action"
const val AGENT = "agent"
const val ASSISTANT_REPLY = "reply"
const val ATTEMPTS = "attempts"
const val CONTEXT = "context"
const val CLIENT = "client"
const val CLIENT_TIME = "client_time"
const val DESCRIPTION = "description"
const val DURATION = "duration"
const val DURATION_MS = "duration_ms"
const val EDUTOOLS = "edutools"
const val EDUTOOLS_VERSION = "edutools_version"
const val EMAIL = "email"
const val ENVIRONMENT = "environment"
const val FRAMEWORK = "framework"
const val FRONTEND_EVENTS = "frontend-events"
const val FULL_NAME = "fullname"
const val HAS_NEXT = "has_next"
const val HINT_LEVEL = "hint_level"
const val ID = "id"
const val IDE_EDITION = "ide_edition"
const val IDE_FILES = "ide_files"
const val IDE_VERSION = "ide_version"
const val IS_COMPLETED = "is_completed"
const val IS_FREE = "is_free"
const val IS_GUEST = "is_guest"
const val IS_NEXT = "is_next"
const val IS_RECOMMENDED = "is_recommended"
const val IS_REMOTE_TESTED = "is_remote_tested"
const val IS_TEMPLATE_BASED = "is_template_based"
const val LANGUAGE = "language"
const val LOCATION = "location"
const val META = "meta"
const val PROFILES = "profiles"
const val PROJECT = "project"
const val PROJECTS = "projects"
const val REASON = "reason"
const val ROUTE = "route"
const val SDK = "sdk"
const val SDK_VERSION = "sdk_version"
const val SIGN_UP = "sign_up"
const val SOLUTIONS = "solutions"
const val SOURCE = "source"
const val STAGES = "stages"
const val STEP_ID = "step"
const val SUBSCRIPTIONS = "subscriptions"
const val SUBSCRIPTION_TYPE = "type"
const val TARGET = "target"
const val THEORY_ID = "theory"
const val TIME_SPENT_EVENTS = "time-spent-events"
const val TITLE = "title"
const val TOKEN = "token"
const val TOPIC = "topic"
const val TOPIC_THEORY = "topic_theory"
const val TRACK_ID = "track_id"
const val TRACKS = "tracks"
const val UPDATED_AT = "updated_at"
const val URL = "url"
const val USERS = "users"
const val USE_IDE = "use_ide"

abstract class WithPaginationMetaData {
  @JsonProperty(META)
  lateinit var meta: PaginationMetaData
}

class PaginationMetaData {
  @JsonProperty(HAS_NEXT)
  var hasNext: Boolean = false
}

class HyperskillAccount : OAuthAccount<HyperskillUserInfo> {
  @TestOnly
  constructor() : super()

  constructor(tokenExpiresIn: Long) : super(tokenExpiresIn)

  override val servicePrefix: String = EduNames.JBA
}

class HyperskillUserInfo : UserInfo {
  @JsonProperty(ID)
  var id: Int = -1

  @JsonProperty(EMAIL)
  var email: String = ""

  @JsonProperty(FULL_NAME)
  var fullname: String = ""

  @JsonProperty(IS_GUEST)
  var isGuest: Boolean = false

  @JsonProperty(PROJECT)
  var hyperskillProjectId: Int? = null

  /**
   * The course selected on the website. A course can be selected without a project, e.g. on a free account.
   * Not saved with the account: the course dialog reads it from the server each time
   */
  @JsonProperty(TRACK_ID)
  @get:Transient
  var trackId: Int? = null

  override fun getFullName(): String {
    return fullname
  }

  override fun toString(): String {
    return getFullName()
  }
}

class HyperskillStepOptions : PyCharmStepOptions {
  constructor()

  constructor(project: Project, task: Task) : super(project, task) {
    val hyperskillAdditionalInfo = HyperskillAdditionalInfo()
    hyperskillAdditionalInfo.files = AdditionalFilesUtils.collectAdditionalFiles(task.course.configurator, project)
    hyperskill = hyperskillAdditionalInfo
  }
}

class HyperskillAdditionalInfo {
  @JsonProperty(FILES)
  var files: List<EduFile>? = null
}

class HyperskillStepSource : StepSource() {
  @JsonProperty(CHECK_PROFILE)
  var checkProfile: String = ""

  @JsonProperty(IS_NEXT)
  var isNext: Boolean = false

  @JsonProperty(IS_COMPLETED)
  var isCompleted: Boolean = false

  @JsonProperty(IS_RECOMMENDED)
  var isRecommended: Boolean = false

  @JsonProperty(IS_REMOTE_TESTED)
  var isRemoteTested: Boolean = false

  @JsonProperty(TITLE)
  var title: String = ""

  /**
   * Hyperskill field to indicate a task's framework.
   * Now it can be 'null' or 'Android'
   * The value 'Android' means that the task must be opened only in Android Studio as an Android project
   */
  @JsonProperty(FRAMEWORK)
  var framework: String? = null

  @JsonProperty(TOPIC)
  var topic: Int? = null

  @JsonProperty(TOPIC_THEORY)
  var topicTheory: Int? = null

  @JsonProperty(UPDATED_AT)
  override var updateDate: Date = Date(0)

}

class Solution {
  @JsonProperty(ID)
  var id: Int = 0

  @JsonProperty(REPLY)
  lateinit var reply: String
}

class User {
  @JsonProperty(ID)
  var id: Int = 0

  @JsonProperty(FULL_NAME)
  var fullname: String = ""
}

// lists

class ProfilesList {
  @JsonProperty(PROFILES)
  lateinit var profiles: List<HyperskillUserInfo>
}

class StagesList : WithPaginationMetaData() {
  @JsonProperty(STAGES)
  lateinit var stages: List<HyperskillStage>
}

class TopicsList : WithPaginationMetaData() {
  @JsonProperty(TOPICS)
  lateinit var topics: List<HyperskillTopic>
}

class ProjectsList {
  @JsonProperty(PROJECTS)
  lateinit var projects: List<HyperskillProject>
}

/**
 * A course of Hyperskill, e.g. "Python Developer". The API calls it a track.
 * It has no programming language: only its projects do
 */
class HyperskillTrack {
  @JsonProperty(ID)
  var id: Int = -1

  @JsonProperty(TITLE)
  var title: String = ""

  @JsonProperty(DESCRIPTION)
  var description: String = ""

  /** Whether the whole course is available on a free account */
  @JsonProperty(IS_FREE)
  var isFree: Boolean = false

  @JsonProperty(PROJECTS)
  var projects: List<Int> = emptyList()
}

class TracksList : WithPaginationMetaData() {
  @JsonProperty(TRACKS)
  lateinit var tracks: List<HyperskillTrack>
}

/** What the learner pays for. Only its type is read: it tells whether the learner can choose a project */
class HyperskillSubscription {
  @JsonProperty(SUBSCRIPTION_TYPE)
  var type: String = ""

  /** Free accounts learn topics only: the server doesn't let them choose a project */
  val isFree: Boolean
    get() = type in FREE_TYPES

  companion object {
    /** The types the server calls "freemium-like" */
    private val FREE_TYPES: Set<String> = setOf("freemium", "mobile only")
  }
}

/** How saving the learner's choice of a course has ended. [code] is the target of the `choose_course` event */
enum class CourseChoiceOutcome(val code: String) {
  SAVED("saved"),

  /** A free account chose a project: only Premium accounts can */
  PREMIUM_REQUIRED("premium_required"),

  FAILED("failed")
}

class SubscriptionsList {
  @JsonProperty(SUBSCRIPTIONS)
  var subscriptions: List<HyperskillSubscription> = emptyList()
}

/**
 * The learner's choice of a course, sent the same way the website sends it. Without a [project] the learner learns the course's topics
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
class HyperskillCourseChoiceUpdate(
  @field:JsonProperty(ID) val id: Int,
  @field:JsonProperty(TRACK_ID) val trackId: Int,
  @field:JsonProperty(PROJECT) val project: Int?
)

class LearningActivitiesList {
  @JsonProperty("learning-activities")
  var activities: List<HyperskillLearningActivity> = emptyList()
}

/**
 * An item of the learner's study plan. The website continues with the next one of them after a completed topic.
 */
class HyperskillLearningActivity {
  @JsonProperty("type")
  var type: Int = -1

  /**
   * The step to start with for [LEARN_TOPIC], the stage for [IMPLEMENT_STAGE].
   */
  @JsonProperty("target_id")
  var targetId: Int? = null

  /**
   * The topic of a [LEARN_TOPIC] activity.
   */
  @JsonProperty("topic_id")
  var topicId: Int? = null

  companion object {
    const val LEARN_TOPIC = 10
    const val IMPLEMENT_STAGE = 20
  }
}

class HyperskillStepsList : WithPaginationMetaData() {
  @JsonProperty(STEPS)
  lateinit var steps: List<HyperskillStepSource>
}

class SolutionsList {
  @JsonProperty(SOLUTIONS)
  lateinit var solutions: List<Solution>
}

class UsersList {
  @JsonProperty(USERS)
  lateinit var users: List<User>
}

class WebSocketConfiguration {
  @JsonProperty(TOKEN)
  lateinit var token: String

  @JsonProperty(URL)
  lateinit var url: String
}

class HyperskillFrontendEvent {
  @JsonProperty(ACTION)
  lateinit var action: HyperskillFrontendEventType

  @JsonProperty(ROUTE)
  lateinit var route: String

  @JsonProperty(CLIENT_TIME)
  @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ss.SSSSSSX")
  var clientTime: Date = Date()

  @JsonProperty(CONTEXT)
  var context: HyperskillFrontendEventContext = HyperskillFrontendEventContext()

  /** What the event is about, e.g. the outcome of a check. The server doesn't accept `null` here, so it is left out */
  @JsonProperty(TARGET)
  @JsonInclude(JsonInclude.Include.NON_NULL)
  var target: String? = null

  /** The server never accepts an event without these fields, and rejects the whole batch that contains one */
  fun hasActionAndRoute(): Boolean = ::action.isInitialized && ::route.isInitialized

  override fun toString(): String {
    return "HyperskillFrontendEvent(action=$action, route='$route', target=$target, clientTime=$clientTime, context=$context)"
  }

}

enum class HyperskillFrontendEventType {
  VIEW,

  /** A check of a solution in the IDE has ended. Its outcome is the event's target */
  CHECK,

  /** A request from the website to open a stage or a problem in the IDE has been handled. Its outcome is the event's target */
  OPEN_IN_IDE,

  /** The IDE has finished setting up a new project. Whether the learner can work in it is the event's target */
  PROJECT_SETUP,

  /** The learner has gone on from a task with **Next**. The status the task was left with is the event's target */
  NEXT,

  /** The plugin has failed with an exception. Its class is the event's target */
  ERROR,

  /** An attempt to install an SDK the course needs, a JDK or a Python interpreter, has ended. Its outcome is the event's target */
  SDK_INSTALL,

  /** The learner has logged in to Hyperskill from the IDE. Where they started is the event's target */
  LOGIN,

  /** The course dialog has been opened. What opened it is the event's target, see [org.hyperskill.academy.learning.newproject.ui.CourseDialogPlace] */
  COURSE_DIALOG,

  /** The learner has chosen a course or a project in the course dialog. How saving the choice ended is the event's target */
  CHOOSE_COURSE,

  /**
   * The learner has done something in the AI assistant, or it has replied. What happened is the event's target, see
   * `AssistantEvent` in the module `hs-ai-assistant`
   */
  ASSISTANT;

  /**
   ** need this as enums are (de)serialized using toString
   *  see mapper settings in [org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector.objectMapper]
   */
  override fun toString(): String {
    return name.lowercase()
  }
}

class HyperskillTimeSpentEvent {
  @JsonProperty(STEP_ID)
  var step: Int = -1

  @JsonProperty(DURATION)
  var duration: Double = 0.0

  override fun toString(): String {
    return "HyperskillTimeSpentEvent(step=$step, duration=$duration)"
  }
}

class HyperskillFrontendEventContext {
  @JsonProperty(CLIENT)
  var client: String = EDUTOOLS

  @JsonProperty(IDE_VERSION)
  var ideVersion: String = with(ApplicationInfo.getInstance()) { "$versionName $fullVersion" }

  @JsonProperty(IDE_EDITION)
  var ideEdition: String = ApplicationNamesInfo.getInstance().editionName ?: ""

  @JsonProperty(EDUTOOLS_VERSION)
  var eduToolsVersion: String? = pluginVersion(EduNames.PLUGIN_ID)

  /** Why the action failed, e.g. an [org.hyperskill.academy.learning.courseFormat.UncheckedReason] code */
  @JsonProperty(REASON)
  @JsonInclude(JsonInclude.Include.NON_NULL)
  var reason: String? = null

  @JsonProperty(DURATION_MS)
  @JsonInclude(JsonInclude.Include.NON_NULL)
  var durationMs: Long? = null

  /** The plugin's code where an error was thrown: `class.method:line` */
  @JsonProperty(LOCATION)
  @JsonInclude(JsonInclude.Include.NON_NULL)
  var location: String? = null

  /** The kind of SDK the plugin tried to install: `jdk` or `python` */
  @JsonProperty(SDK)
  @JsonInclude(JsonInclude.Include.NON_NULL)
  var sdk: String? = null

  /** The version of the SDK the plugin tried to install, e.g. `17` or `3.12.10` */
  @JsonProperty(SDK_VERSION)
  @JsonInclude(JsonInclude.Include.NON_NULL)
  var sdkVersion: String? = null

  /** How many times the learner started to log in before it succeeded, this time included */
  @JsonProperty(ATTEMPTS)
  @JsonInclude(JsonInclude.Include.NON_NULL)
  var attempts: Int? = null

  /** Whether the learner started the login with **Create a free account** */
  @JsonProperty(SIGN_UP)
  @JsonInclude(JsonInclude.Include.NON_NULL)
  var signUp: Boolean? = null

  /**
   * What started the action when it wasn't the learner or the website: what asked the IDE to open a task, e.g.
   * `course_dialog`, or the plugin that showed the AI assistant by itself, `first_start`. For **Next**, where it was
   * clicked if not under the task: `assistant`
   */
  @JsonProperty(SOURCE)
  @JsonInclude(JsonInclude.Include.NON_NULL)
  var source: String? = null

  /** The agent that wrote a reply of the AI assistant, e.g. `claude`, or `prepared` for the replies written by hand */
  @JsonProperty(AGENT)
  @JsonInclude(JsonInclude.Include.NON_NULL)
  var agent: String? = null

  /** What the AI assistant has replied with, e.g. `hint` or `walkthrough` */
  @JsonProperty(ASSISTANT_REPLY)
  @JsonInclude(JsonInclude.Include.NON_NULL)
  var reply: String? = null

  /** The number of the hint that the AI assistant has given, from 1 to 4 */
  @JsonProperty(HINT_LEVEL)
  @JsonInclude(JsonInclude.Include.NON_NULL)
  var hintLevel: Int? = null

  override fun toString(): String {
    return "HyperskillFrontendEventContext(client=$client, ideVersion=$ideVersion, ideEdition=$ideEdition, " +
           "eduToolsVersion=$eduToolsVersion, reason=$reason, durationMs=$durationMs, location=$location, " +
           "sdk=$sdk, sdkVersion=$sdkVersion, attempts=$attempts, signUp=$signUp, source=$source, agent=$agent, " +
           "reply=$reply, hintLevel=$hintLevel)"
  }
}

class HyperskillFrontendEventList {
  @JsonProperty(FRONTEND_EVENTS)
  lateinit var events: List<HyperskillFrontendEvent>
}

class HyperskillTimeSpentEventList {
  @JsonProperty(TIME_SPENT_EVENTS)
  lateinit var events: List<HyperskillTimeSpentEvent>
}
