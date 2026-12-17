plugins {
  id("intellij-plugin-module-conventions")
  alias(libs.plugins.kotlinSerializationPlugin)
}

dependencies {
  intellijPlatform {
    intellijIde(baseVersion)

    intellijPlugins(mcpServerPlugin)
  }

  implementation(project(":intellij-plugin:hs-core"))
  // The results of the tools are serialized by the MCP server with kotlinx.serialization of the IDE.
  // The serialization plugin needs the library at compile time, see the same dependency in hs-core
  compileOnly(libs.kotlinx.serialization) {
    excludeKotlinDeps()
  }
  // `hs-core` brings it at runtime
  compileOnly(libs.jsoup)

  testImplementation(project(":intellij-plugin:hs-core", "testOutput"))
}
