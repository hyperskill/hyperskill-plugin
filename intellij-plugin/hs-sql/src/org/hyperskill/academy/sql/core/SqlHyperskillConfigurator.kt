package org.hyperskill.academy.sql.core

import org.hyperskill.academy.EducationalCoreIcons
import org.hyperskill.academy.learning.configuration.PlainTextConfigurator
import org.hyperskill.academy.learning.newproject.EmptyProjectSettings
import org.hyperskill.academy.learning.stepik.hyperskill.HyperskillConfigurator
import javax.swing.Icon

/**
 * Hyperskill projects in SQL. The server checks each stage: a `sql` step runs the query from `query.sql`, and a stage
 * tested with Python (`hyperskill_python`) gets the learner's `main.sql`. So the project needs no build system and no
 * runtime, only an IDE that knows SQL: DataGrip, or any IDE with Database Tools.
 */
class SqlHyperskillConfigurator : HyperskillConfigurator<EmptyProjectSettings>(SqlFilesConfigurator())

/**
 * The base of [SqlHyperskillConfigurator]: SQL files, nothing to build or run.
 */
class SqlFilesConfigurator : PlainTextConfigurator() {
  override val isEnabled: Boolean
    get() = true

  override val logo: Icon
    get() = EducationalCoreIcons.Language.Sql
}
