plugins {
  id("intellij-plugin-module-conventions")
}

dependencies {
  intellijPlatform {
    intellijIde(baseVersion)
  }

  implementation(project(":intellij-plugin:hs-core"))
  // Both libraries are there at runtime: the IDE provides the first one, and `hs-core` brings the second one
  compileOnly(libs.kotlinx.serialization) {
    excludeKotlinDeps()
  }
  compileOnly(libs.jsoup)

  testImplementation(project(":intellij-plugin:hs-core", "testOutput"))
  // The tests read the data of questions in the format of the server. `hs-core` brings the library at runtime
  testCompileOnly(libs.jackson.dataformat.yaml)
}

tasks.test {
  // `SolutionCheckLiveTest` asks a live agent, so it is off unless asked for: `-PassistantLive=claude`
  providers.gradleProperty("assistantLive").orNull?.let { systemProperty("hyperskill.assistant.live", it) }
  providers.gradleProperty("assistantLiveCases").orNull?.let { systemProperty("hyperskill.assistant.live.cases", it) }
}
