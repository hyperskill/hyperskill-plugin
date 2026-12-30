package org.hyperskill.academy.uitest

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * A local stand-in for the Hyperskill API, for the IDE under test.
 *
 * It serves the projects recorded by `scripts/ui-tests/record_hyperskill_fixtures.py` and keeps the attempts and
 * submissions the IDE posts in memory, the way the server does:
 * - a submission of a locally checked stage carries the score the IDE has determined, and is accepted with it;
 * - a submission of a remotely checked stage is `evaluation` first, and [remoteCheck] decides it when the IDE asks again.
 *
 * It can also serve the steps of [topics], whose answers [answerCheck] decides, and leads from one topic to the next one,
 * and the courses of [catalog], which the course dialog lists.
 *
 * Every request is logged in [requests]. Requests it doesn't know get 404 and are also listed in [unhandledRequests],
 * so a test can tell an endpoint missing here from a bug in the plugin.
 */
class HyperskillMockServer(
  projectIds: List<Int>,
  private val topics: TopicsFixture? = null,
  private val catalog: CatalogFixture? = null,
) : AutoCloseable {
  private val server: HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
  // Without it, one request that waits would hold all the others
  private val executor: ExecutorService = Executors.newCachedThreadPool()
  private val fixtures: Map<Int, ProjectFixture> = projectIds.associateWith { ProjectFixture.load(it) }
  private val steps: Map<Int, JsonObject> = (fixtures.values.flatMap { it.steps } + topics?.steps.orEmpty()).associateBy { it.int("id") }

  private val ids = AtomicInteger(1000)
  private val attempts = ConcurrentHashMap<Int, JsonObject>()
  private val submissions = ConcurrentHashMap<Int, JsonObject>()

  /** The steps of the topics that are read or solved */
  val completedSteps: MutableSet<Int> = ConcurrentHashMap.newKeySet()

  val requests: MutableList<String> = CopyOnWriteArrayList()
  val unhandledRequests: MutableList<String> = CopyOnWriteArrayList()

  /** Decides a remotely checked submission from its step and files (name to text). `true` is a correct solution */
  @Volatile
  var remoteCheck: (step: Int, files: Map<String, String>) -> Boolean = { _, _ -> true }

  /**
   * Decides a submission of a step of a topic. `null` is for a right answer, and for a wrong one it is the comment of the server:
   * an empty one for a question, the failed test for a problem with code
   */
  @Volatile
  var answerCheck: (step: Int, reply: JsonObject) -> String? = { _, _ -> null }

  @Volatile
  private var authorFiles = CountDownLatch(0)

  /**
   * Makes the server slow to give the author's files of the stages, until [releaseAuthorFiles]. The plugin asks for them
   * without the learner's account, as with it the server returns the learner's files
   */
  fun holdAuthorFiles() {
    authorFiles = CountDownLatch(1)
  }

  fun releaseAuthorFiles() = authorFiles.countDown()

  val url: String get() = "http://127.0.0.1:${server.address.port}"

  init {
    server.createContext("/") { exchange ->
      try {
        handle(exchange)
      }
      catch (e: Throwable) {
        unhandledRequests += "${exchange.requestMethod} ${exchange.requestURI}: $e"
        respond(exchange, 500, buildJsonObject { put("detail", e.toString()) })
      }
      finally {
        exchange.close()
      }
    }
    server.executor = executor
    server.start()
  }

  /** Submissions the IDE has posted for [step], newest first */
  fun submissionsOf(step: Int): List<JsonObject> =
    submissions.values.filter { it.int("step") == step }.sortedByDescending { it.int("id") }

  private fun handle(exchange: HttpExchange) {
    val method = exchange.requestMethod
    val path = exchange.requestURI.rawPath.trimEnd('/')
    val query = parseQuery(exchange.requestURI.rawQuery)
    val body = exchange.requestBody.readBytes().decodeToString()
    // Not the plugin: developer tools such as Orca look at what every new local server shows
    if (path.isEmpty()) return respond(exchange, 404, buildJsonObject { put("detail", "Not found") })
    requests += "$method ${exchange.requestURI}"

    if (path == "/api/steps" && "ids" in query && "Authorization" !in exchange.requestHeaders) authorFiles.await()

    val segments = path.removePrefix("/api/").split('/')
    val response: JsonElement? = when {
      method == "GET" && path == "/api/profiles/current" -> list("profiles", profile())
      method == "GET" && segments.size == 2 && segments[0] == "users" -> list("users", profile())
      method == "GET" && segments.size == 2 && segments[0] == "projects" -> fixtures[segments[1].toInt()]?.project
      method == "GET" && segments.size == 4 && segments[0] == "projects" && segments[2] == "additional-files" ->
        fixtures[segments[1].toInt()]?.additionalFiles
      method == "GET" && path == "/api/tracks" && catalog != null -> list("tracks", *catalog.courses.toTypedArray())
      method == "GET" && path == "/api/projects" && catalog != null -> {
        val requested = query.getValue("ids").split(',').map { it.trim().toInt() }
        list("projects", *catalog.projects.filter { it.int("id") in requested }.toTypedArray())
      }
      method == "GET" && path == "/api/stages" -> fixtures[query.getValue("project").toInt()]?.stages
      method == "GET" && path == "/api/steps" && "ids" in query -> {
        val requested = query.getValue("ids").split(',').map { it.trim().toInt() }
        list("steps", *requested.mapNotNull { steps[it]?.withProgress() }.toTypedArray())
      }
      method == "GET" && path == "/api/steps" && "topic" in query -> {
        val topic = query.getValue("topic").toInt()
        list("steps", *topics?.steps.orEmpty().filter { it.int("topic") == topic }.map { it.withProgress() }.toTypedArray())
      }
      method == "POST" && segments.size == 3 && segments[0] == "steps" && segments[2] == "complete" -> {
        completedSteps += segments[1].toInt()
        JsonObject(emptyMap())
      }
      method == "GET" && path == "/api/learning-activities/next" -> nextActivity()
      method == "GET" && path == "/api/topics" -> list("topics")
      method == "GET" && path == "/api/submissions" -> {
        val requested = query["step"].orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }.toSet()
        list("submissions", *requested.flatMap { submissionsOf(it) }.toTypedArray())
      }
      method == "GET" && segments.size == 2 && segments[0] == "submissions" -> {
        val submission = submissions[segments[1].toInt()] ?: return respond(exchange, 404, list("submissions"))
        list("submissions", decide(submission))
      }
      method == "GET" && path == "/api/attempts" -> {
        val step = query["step"]?.toIntOrNull()
        list("attempts", *attempts.values.filter { it.int("step") == step }.sortedByDescending { it.int("id") }.toTypedArray())
      }
      method == "POST" && path == "/api/attempts" -> list("attempts", newAttempt(Json.parseToJsonElement(body).jsonObject))
      method == "POST" && path == "/api/submissions" -> list("submissions", newSubmission(Json.parseToJsonElement(body).jsonObject))
      // There is no web socket here: the IDE submits the code itself then, and asks for the verdict
      method == "POST" && path == "/api/ws" -> return respond(exchange, 404, buildJsonObject { put("detail", "Not found") })
      method == "POST" && (path == "/api/frontend-events" || path == "/api/time-spent-events") -> JsonObject(emptyMap())
      else -> null
    }
    if (response == null) {
      unhandledRequests += "$method ${exchange.requestURI}"
      respond(exchange, 404, buildJsonObject { put("detail", "Not found") })
      return
    }
    respond(exchange, if (method == "POST") 201 else 200, response)
  }

  private fun profile(): JsonObject = buildJsonObject {
    put("id", USER_ID)
    put("email", "")
    put("fullname", USER_NAME)
    put("is_guest", false)
    put("project", fixtures.keys.firstOrNull())
  }

  private fun JsonObject.withProgress(): JsonObject =
    if (int("id") in completedSteps) JsonObject(this + mapOf("is_completed" to JsonPrimitive(true))) else this

  /** The study plan goes through the topics in their order: the next one starts with its theory */
  private fun nextActivity(): JsonObject {
    val next = topics?.steps.orEmpty().firstOrNull { it.int("id") !in completedSteps }
    return buildJsonObject {
      put("learning-activities", buildJsonArray {
        if (next != null) {
          add(buildJsonObject {
            put("type", LEARN_TOPIC)
            put("target_id", next.int("id"))
            put("topic_id", next.int("topic"))
          })
        }
      })
    }
  }

  private fun newAttempt(request: JsonObject): JsonObject {
    val id = ids.incrementAndGet()
    val step = request.int("step")
    val attempt = buildJsonObject {
      put("id", id)
      put("step", step)
      put("dataset", topics?.datasets?.get(step) ?: JsonPrimitive(""))
      put("status", "active")
      put("time", Instant.now().toString())
      put("user", USER_ID.toString())
    }
    attempts[id] = attempt
    return attempt
  }

  private fun newSubmission(request: JsonObject): JsonObject {
    val id = ids.incrementAndGet()
    val attempt = request.int("attempt")
    val step = attempts[attempt]?.int("step") ?: error("Submission for unknown attempt $attempt")
    val reply = request["reply"]?.jsonObject ?: JsonObject(emptyMap())
    val score = reply["score"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
    val status = when {
      isRemotelyChecked(step) -> EVALUATION
      score == null -> error("Submission of a locally checked step $step without a score")
      score.toDouble() >= 1.0 -> CORRECT
      else -> WRONG
    }
    val submission = buildJsonObject {
      put("id", id)
      put("attempt", attempt)
      put("step", step)
      put("status", status)
      put("hint", "")
      put("feedback", "")
      put("time", Instant.now().toString())
      put("reply", reply)
    }
    submissions[id] = submission
    return submission
  }

  /** A remotely checked submission gets its verdict when the IDE asks for it the first time */
  private fun decide(submission: JsonObject): JsonObject {
    if (submission.string("status") != EVALUATION) return submission
    val reply = submission["reply"]?.jsonObject ?: JsonObject(emptyMap())
    val step = submission.int("step")
    val isInTopic = topics?.steps.orEmpty().any { it.int("id") == step }
    val comment = when {
      isInTopic -> answerCheck(step, reply)
      remoteCheck(step, filesOf(reply)) -> null
      else -> "Wrong answer in test #1"
    }
    if (isInTopic && comment == null) completedSteps += step
    val decided = JsonObject(submission + mapOf(
      "status" to JsonPrimitive(if (comment == null) CORRECT else WRONG),
      "hint" to JsonPrimitive(comment.orEmpty()),
    ))
    submissions[submission.int("id")] = decided
    return decided
  }

  private fun filesOf(reply: JsonObject): Map<String, String> =
    reply["solution"]?.jsonArray.orEmpty().associate { it.jsonObject.string("name") to it.jsonObject.string("text") } +
    // A `sql` step is answered with the text of its query file
    listOfNotNull(reply["solve_sql"]?.jsonPrimitive?.content?.let { SQL_QUERY_FILE to it })

  /** Stages the server tests, and everything that is not a stage tested in the IDE: questions, code problems, `sql` steps */
  private fun isRemotelyChecked(step: Int): Boolean {
    val source = steps[step] ?: return false
    return source["is_remote_tested"]?.jsonPrimitive?.content == "true" ||
           source["block"]?.jsonObject?.string("name") != LOCALLY_TESTED_BLOCK
  }

  override fun close() {
    releaseAuthorFiles()
    server.stop(0)
    executor.shutdownNow()
  }

  /** What one project's recording holds, see `scripts/ui-tests/record_hyperskill_fixtures.py` */
  class ProjectFixture(
    val project: JsonObject,
    val stages: JsonObject,
    val steps: List<JsonObject>,
    val additionalFiles: JsonObject,
  ) {
    /** The text of [file] of the stage with [index], as the author wrote it */
    fun fileText(index: Int, file: String): String {
      val step = steps.first { it.int("id") == stageSteps[index] }
      val files = step["block"]!!.jsonObject["options"]!!.jsonObject["files"]!!.jsonArray.map { it.jsonObject }
      return files.first { it.string("name") == file }.string("text")
    }

    /** Step ids of the stages, in stage order */
    val stageSteps: List<Int> get() = stages["stages"]!!.jsonArray.map { it.jsonObject.int("step") }
    val stageIds: List<Int> get() = stages["stages"]!!.jsonArray.map { it.jsonObject.int("id") }

    companion object {
      fun load(projectId: Int): ProjectFixture {
        fun read(name: String): JsonObject {
          val resource = "/hyperskill/project-$projectId/$name"
          val text = ProjectFixture::class.java.getResource(resource)?.readText()
                     ?: error("No recording $resource: run scripts/ui-tests/record_hyperskill_fixtures.py $projectId")
          return Json.parseToJsonElement(text).jsonObject
        }
        return ProjectFixture(
          project = read("project.json"),
          stages = read("stages.json"),
          steps = read("steps.json")["steps"]!!.jsonArray.map { it.jsonObject },
          additionalFiles = read("additional_files.json"),
        )
      }
    }
  }

  /** The steps of topics and, for the questions, the options. They are made up for the tests */
  class TopicsFixture(val steps: List<JsonObject>, val datasets: Map<Int, JsonObject>) {
    companion object {
      fun load(): TopicsFixture {
        val text = checkNotNull(TopicsFixture::class.java.getResource("/hyperskill/topics.json")).readText()
        val json = Json.parseToJsonElement(text).jsonObject
        return TopicsFixture(
          steps = json["steps"]!!.jsonArray.map { it.jsonObject },
          datasets = json["datasets"]!!.jsonObject.entries.associate { (step, dataset) -> step.toInt() to dataset.jsonObject }
        )
      }
    }
  }

  /** The courses, which the API calls tracks, and their projects. They are made up for the tests */
  class CatalogFixture(val courses: List<JsonObject>, val projects: List<JsonObject>) {
    companion object {
      fun load(): CatalogFixture {
        val text = checkNotNull(CatalogFixture::class.java.getResource("/hyperskill/catalog.json")).readText()
        val json = Json.parseToJsonElement(text).jsonObject
        return CatalogFixture(
          courses = json["tracks"]!!.jsonArray.map { it.jsonObject },
          projects = json["projects"]!!.jsonArray.map { it.jsonObject },
        )
      }
    }
  }

  companion object {
    const val USER_ID: Int = 1
    const val USER_NAME: String = "UI Test"

    /** The file a `sql` step is answered with, `QuizTask.SQL_FILE_NAME` */
    const val SQL_QUERY_FILE: String = "query.sql"
    private const val LOCALLY_TESTED_BLOCK = "pycharm"

    /** The type of an activity of the study plan, `HyperskillLearningActivity.LEARN_TOPIC` */
    private const val LEARN_TOPIC = 10

    private const val EVALUATION = "evaluation"
    private const val CORRECT = "correct"
    private const val WRONG = "wrong"

    private fun list(key: String, vararg items: JsonObject): JsonObject = buildJsonObject {
      put("meta", buildJsonObject {
        put("page", 1)
        put("has_next", false)
        put("has_previous", false)
      })
      put(key, buildJsonArray { items.forEach { add(it) } })
    }

    private fun respond(exchange: HttpExchange, code: Int, body: JsonElement) {
      val bytes = body.toString().encodeToByteArray()
      exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
      exchange.sendResponseHeaders(code, bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> =
      rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.associate {
        val name = it.substringBefore('=')
        val value = it.substringAfter('=', "")
        URLDecoder.decode(name, Charsets.UTF_8) to URLDecoder.decode(value, Charsets.UTF_8)
      }

    private fun JsonObject.int(key: String): Int = getValue(key).jsonPrimitive.int
    private fun JsonObject.string(key: String): String = get(key)?.takeIf { it !is JsonNull }?.jsonPrimitive?.content.orEmpty()

    @Suppress("unused")
    private fun JsonObject.intOrNull(key: String): Int? = get(key)?.takeIf { it !is JsonNull }?.jsonPrimitive?.intOrNull

    @Suppress("unused")
    private val emptyArray = JsonArray(emptyList())
  }
}
