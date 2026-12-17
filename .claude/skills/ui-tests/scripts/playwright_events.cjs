// A Playwright reporter for ui_tests.py: one line `@@uit <json>` on stdout for every test, every `test.step` and the end
// of the run. Attachments that are bodies, such as the extension's log, are written to files in $UIT_RUN_DIR, so the
// result can name them. Plain CommonJS, so the checkout under test needs nothing else.
const fs = require("node:fs");
const path = require("node:path");

const ANSI = /\x1b\[[0-9;]*m/g;

function emit(event) {
  process.stdout.write(`@@uit ${JSON.stringify(event)}\n`);
}

function message(error) {
  return (error.message || String(error.value || "")).replace(ANSI, "");
}

function saveBody(test, attachment) {
  const runDir = process.env.UIT_RUN_DIR;
  if (!runDir || !attachment.body) return undefined;
  const dir = path.join(runDir, "attachments", test.title.replace(/[^\w.-]+/g, "-").slice(0, 80));
  fs.mkdirSync(dir, { recursive: true });
  const file = path.join(dir, attachment.name.replace(/[^\w.-]+/g, "-"));
  fs.writeFileSync(file, attachment.body);
  return file;
}

class UiTestEvents {
  onBegin(config, suite) {
    emit({ event: "begin", total: suite.allTests().length });
  }

  onTestBegin(test) {
    emit({ event: "test", title: test.title, file: test.location.file });
  }

  onStepBegin(test, result, step) {
    if (step.category === "test.step") emit({ event: "step", test: test.title, title: step.title });
  }

  onTestEnd(test, result) {
    emit({
      event: "test-end",
      title: test.title,
      status: result.status,
      duration_ms: result.duration,
      error: result.errors.map(message).join("\n\n") || undefined,
      attachments: result.attachments
        .map((attachment) => ({ name: attachment.name, contentType: attachment.contentType, path: attachment.path || saveBody(test, attachment) }))
        .filter((attachment) => attachment.path),
    });
  }

  onError(error) {
    emit({ event: "error", message: message(error) });
  }

  onEnd(result) {
    emit({ event: "end", status: result.status });
  }

  printsToStdio() {
    return false;
  }
}

module.exports = UiTestEvents;
