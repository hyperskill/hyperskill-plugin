package org.hyperskill.academy.assistant;

import com.intellij.openapi.util.IconLoader;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;

/**
 * The face of the assistant is the Hyperskill mascot, drawn after two pictures of the team: the simplified head for small places
 * and the full figure for the greeting. The face that thinks is in neither of them: it is the simplified head with both eyes open.
 */
public final class AssistantIcons {
  public static final Icon ToolWindow = load("assistantToolWindow.svg"); // 16x16
  public static final Icon Gutter = load("mascotGutter.svg"); // 14x14
  public static final Icon Mascot = load("mascot.svg"); // 28x19
  public static final Icon MascotThinking = load("mascotThinking.svg"); // 28x19
  public static final Icon MascotHappy = load("mascotHappy.svg"); // 28x19
  public static final Icon MascotGreeting = load("mascotGreeting.svg"); // 72x67
  public static final Icon Send = load("send.svg"); // 16x16

  private static @NotNull Icon load(@NotNull String name) {
    return IconLoader.getIcon("/icons/org/hyperskill/academy/assistant/" + name, AssistantIcons.class);
  }
}
