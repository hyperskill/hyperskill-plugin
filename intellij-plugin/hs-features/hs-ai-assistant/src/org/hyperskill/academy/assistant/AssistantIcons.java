package org.hyperskill.academy.assistant;

import com.intellij.openapi.util.IconLoader;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;

/**
 * The face of the assistant is the Hyperskill mascot: its head, the one of {@code design/mascot}, in the chat and next to a line,
 * and the full figure for the greeting. The heads of 24 pixels are the simpler ones the design has for small places.
 */
public final class AssistantIcons {
  public static final Icon ToolWindow = load("assistantToolWindow.svg"); // 16x16
  public static final Icon Gutter = load("mascotGutter.svg"); // 14x14
  public static final Icon Mascot = load("mascot.svg"); // 24x24
  /** The head that winks, when the task is solved */
  public static final Icon MascotHappy = load("mascotHappy.svg"); // 24x24
  /** The head at the top of the chat */
  public static final Icon MascotAvatar = load("mascotAvatar.svg"); // 32x32
  public static final Icon MascotGreeting = load("mascotGreeting.svg"); // 72x67
  public static final Icon Send = load("send.svg"); // 16x16

  private static @NotNull Icon load(@NotNull String name) {
    return IconLoader.getIcon("/icons/org/hyperskill/academy/assistant/" + name, AssistantIcons.class);
  }
}
