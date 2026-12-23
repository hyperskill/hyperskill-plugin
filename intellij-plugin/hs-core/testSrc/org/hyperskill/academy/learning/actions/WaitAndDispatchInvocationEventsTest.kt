package org.hyperskill.academy.learning.actions

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.invokeLater
import org.hyperskill.academy.learning.EduTestCase
import org.junit.Test

class WaitAndDispatchInvocationEventsTest : EduTestCase() {

  @Test
  fun `test events the task has posted before its end are dispatched`() {
    repeat(20) {
      var isDispatched = false
      val future = ApplicationManager.getApplication().executeOnPooledThread {
        // Long enough for the waiting to dispatch the events already in the queue and to wait for the task itself
        Thread.sleep(3)
        invokeLater { isDispatched = true }
      }
      EduActionUtils.waitAndDispatchInvocationEvents(future)
      assertTrue("The event posted by the task is not dispatched", isDispatched)
    }
  }
}
