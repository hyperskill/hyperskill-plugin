package org.hyperskill.academy.assistant.backend;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Behaves like the program of Claude Code: waits for a line of JSON on its input and prints the reply as lines of JSON.
 * It is started as a separate process, so it uses nothing but the JDK. The first argument says what to do, the rest are
 * the arguments that the plugin passes.
 */
public final class FakeClaude {
  public static void main(String[] args) throws IOException, InterruptedException {
    PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
    String mode = args[0];
    String[] arguments = Arrays.copyOfRange(args, 1, args.length);
    if (arguments.length > 0 && arguments[0].equals("auth")) {
      out.println("{\"loggedIn\": " + mode.equals("reply") + "}");
      System.exit(mode.equals("reply") ? 0 : 1);
    }
    if (mode.equals("refuse")) {
      out.println("error: unknown option '--tools'");
      System.exit(1);
    }
    String message = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)).readLine();
    out.println("{\"type\":\"system\",\"subtype\":\"init\",\"tools\":[]}");
    if (mode.equals("hang")) {
      Thread.sleep(60_000);
    }
    if (mode.equals("error")) {
      out.println("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":true,\"result\":\"Not logged in\"}");
      return;
    }
    if (mode.equals("die")) {
      return;
    }
    delta(out, "@line main.py:5\\n");
    // These symbols arrive whole only when the plugin reads the output as UTF-8
    delta(out, "π ≈ 3.14, ");
    delta(out, "\\\"→\\\"");
    String details = " " + quote(Arrays.toString(arguments)) + " " + quote(message);
    delta(out, details);
    out.println("{\"type\":\"assistant\",\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"the whole text\"}]}}");
    out.println("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"the whole text\"}");
  }

  private static void delta(PrintStream out, String text) {
    out.println("{\"type\":\"stream_event\",\"event\":{\"type\":\"content_block_delta\",\"index\":0," +
                "\"delta\":{\"type\":\"text_delta\",\"text\":\"" + text + "\"}}}");
  }

  private static String quote(String text) {
    return text.replace("\\", "\\\\").replace("\"", "\\\"");
  }
}
