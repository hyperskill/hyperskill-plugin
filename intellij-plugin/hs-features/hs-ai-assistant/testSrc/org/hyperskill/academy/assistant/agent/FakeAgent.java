package org.hyperskill.academy.assistant.agent;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Behaves like one of the programs of {@link AgentType}: takes a request from its input and prints the reply in the format
 * of this program. It is started as a separate process, so it uses nothing but the JDK.
 * <p>
 * The first argument says which program it is, the second one what happens, the rest are the arguments that the plugin passes.
 * The reply ends with these arguments and the request, so a test can see what the program has got.
 * <p>
 * A request to the judge of the replies is answered with {@code NO}, in the mode {@code leak} with {@code YES} and in the mode
 * {@code unsure} with neither. In the mode {@code block} a reply ends with a block of code that is in none of the texts of the task.
 */
public final class FakeAgent {
  /** These symbols arrive whole only when the plugin reads the output as UTF-8. */
  private static final List<String> REPLY = List.of("@line main.py:5\n", "π ≈ 3.14, ", "\"→\"");

  /** How a request to the judge ends. */
  private static final String JUDGE_QUESTION = "Answer YES or NO.";

  public static final String NEW_CODE = "\n```\nif not numbers:\n    return 0\n```";

  private final PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
  private final String program;
  private final String mode;
  private final List<String> arguments;

  private FakeAgent(String program, String mode, List<String> arguments) {
    this.program = program;
    this.mode = mode;
    this.arguments = arguments;
  }

  public static void main(String[] args) throws IOException, InterruptedException {
    List<String> all = Arrays.asList(args);
    System.exit(new FakeAgent(all.get(0), all.get(1), all.subList(2, all.size())).run());
  }

  private int run() throws IOException, InterruptedException {
    if (arguments.equals(List.of("--version"))) {
      out.println(version());
      return 0;
    }
    if (arguments.equals(List.of("auth", "status")) || arguments.equals(List.of("login", "status")) ||
        arguments.equals(List.of("login", "--status"))) {
      return mode.equals("signed-out") ? 1 : 0;
    }
    String unknown = unknownSetting();
    if (unknown != null) {
      System.err.println("Error: unknown configuration field `" + unknown + "` in -c/--config override");
      return 1;
    }
    if (arguments.size() > 1 && arguments.subList(0, 2).equals(List.of("features", "list"))) {
      return 0;
    }
    if (mode.equals("refuse")) {
      System.err.println("error: unknown option '--tools'");
      return 2;
    }
    if (mode.equals("crash")) {
      for (int i = 1; i <= 10; i++) System.err.println(i + " " + "minified code ".repeat(1000));
      return 1;
    }
    String request = read();
    if (mode.equals("hang")) {
      Thread.sleep(60_000);
    }
    if (mode.equals("die")) {
      return 0;
    }
    if (mode.equals("error")) {
      return fail("You've hit your limit");
    }
    if (request.contains(JUDGE_QUESTION)) {
      respond(List.of(switch (mode) {
        case "leak" -> "YES";
        case "unsure" -> "It depends.";
        default -> "NO";
      }));
      return 0;
    }
    if (mode.equals("block")) {
      reply(String.join("", REPLY) + NEW_CODE);
      return 0;
    }
    reply(String.join("", REPLY) + " " + arguments + " " + request);
    if (mode.equals("stay")) {
      Thread.sleep(60_000);
    }
    return 0;
  }

  private String version() {
    return switch (program) {
      case "claude" -> "2.1.302 (Claude Code)";
      case "codex" -> "codex-cli 0.178.0-alpha.5";
      case "copilot" -> "GitHub Copilot CLI " + (mode.equals("old") ? "1.0.98" : "1.0.120") + ".";
      default -> "1.4.0";
    };
  }

  /** The old version of Codex knows fewer settings, and it doesn't start when it meets an unknown one. */
  private String unknownSetting() {
    if (!program.equals("codex") || !mode.equals("old")) return null;
    for (String argument : arguments) {
      if (argument.startsWith("agents.")) return "agents";
      if (argument.startsWith("features.sleep_tool=")) return "features.sleep_tool";
    }
    return null;
  }

  /** Claude Code answers when it has got a line, the others wait for the end of the input. */
  private String read() throws IOException {
    if (!program.equals("claude")) return new String(System.in.readAllBytes(), StandardCharsets.UTF_8);
    return new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)).readLine();
  }

  private int fail(String reason) {
    String text = quote(reason);
    switch (program) {
      case "claude" -> out.println("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":true,\"result\":" + text + "}");
      case "codex" -> {
        out.println("{\"type\":\"error\",\"message\":" + text + "}");
        out.println("{\"type\":\"turn.failed\",\"error\":{\"message\":" + text + "}}");
      }
      case "copilot" -> System.err.println(reason);
      default -> out.println("{\"event\":\"result\",\"result\":{\"status\":\"ERROR\",\"error\":" + text + "}}");
    }
    return 1;
  }

  private void reply(String text) {
    String end = text.substring(String.join("", REPLY).length());
    List<String> parts = new ArrayList<>(REPLY);
    parts.add(end);
    respond(parts);
  }

  private void respond(List<String> parts) {
    String text = String.join("", parts);
    switch (program) {
      case "claude" -> {
        out.println("{\"type\":\"system\",\"subtype\":\"init\",\"tools\":[]}");
        for (String part : parts) claudePart(part);
        out.println("{\"type\":\"assistant\",\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"the whole text\"}]}}");
        out.println("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"the whole text\"}");
      }
      case "codex" -> {
        out.println("{\"type\":\"thread.started\",\"thread_id\":\"1\"}");
        out.println("{\"type\":\"turn.started\"}");
        String warning = quote("Code mode will fail closed");
        out.println("{\"type\":\"item.completed\",\"item\":{\"id\":\"item_0\",\"type\":\"error\",\"message\":" + warning + "}}");
        String reply = quote(text);
        out.println("{\"type\":\"item.completed\",\"item\":{\"id\":\"item_1\",\"type\":\"agent_message\",\"text\":" + reply + "}}");
        out.println("{\"type\":\"turn.completed\",\"usage\":{\"output_tokens\":10}}");
      }
      case "copilot" -> out.println(text);
      default -> {
        out.println("{\"event\":\"step_update\",\"step_update\":{\"step_type\":\"thinking\",\"text_delta\":\"hm\"}}");
        for (String part : parts) antigravityPart(part);
        out.println("{\"event\":\"result\",\"result\":{\"status\":\"SUCCESS\",\"response\":\"the whole text\"}}");
      }
    }
  }

  private void claudePart(String text) {
    out.println("{\"type\":\"stream_event\",\"event\":{\"type\":\"content_block_delta\",\"index\":0," +
                "\"delta\":{\"type\":\"text_delta\",\"text\":" + quote(text) + "}}}");
  }

  private void antigravityPart(String text) {
    out.println("{\"event\":\"step_update\",\"step_update\":{\"step_type\":\"agent_response\",\"text_delta\":" + quote(text) + "}}");
  }

  private static String quote(String text) {
    return '"' + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t") + '"';
  }
}
