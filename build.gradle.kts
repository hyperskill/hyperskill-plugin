import org.gradle.plugins.ide.idea.model.IdeaLanguageLevel

plugins {
  idea
  id("common-conventions")
}

idea {
  project {
    vcs = "Git"
    jdkName = "25"
    languageLevel = IdeaLanguageLevel("25")
  }
  module {
    excludeDirs.add(file("dependencies"))
    // The IntelliJ Platform Gradle plugin excludes this folder only in the subprojects that apply it,
    // so the root module, whose content root contains it, has to exclude it itself
    excludeDirs.add(file(".intellijPlatform"))
  }
}
