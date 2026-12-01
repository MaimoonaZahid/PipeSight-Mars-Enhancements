# Optional local study logging

The pipeline analyzer has an opt-in checkbox named **Local study logging**. It
is off by default. When enabled, one JSON object is retained for each submitted
predict-first exercise. The **Export study JSONL** button writes the retained
objects as UTF-8 JSON Lines to a file selected by the user. No network calls,
telemetry services, or background uploads are performed.

Each line contains exactly:

- `anonymousSessionId`: a random UUID created when the analyzer dialog opens.
  It is not derived from the user, machine, account, or source code.
- `exerciseId`: the editable exercise label shown in the dialog.
- `predictions`: an object mapping dynamic instruction index to the student’s
  predicted stall-cycle count.
- `truth`: an object mapping dynamic instruction index to the model’s actual
  stall-cycle count for the selected configuration.
- `timeTakenMs`: elapsed time from displaying the prediction form to submission.
- `diagnosedMisconception`: the highest-agreement mutant name(s), including all
  ties.
- `config`: forwarding mode, register-file timing, branch-resolution stage,
  branch policy, delay-slot setting, and predictor table size.

The logger does not record source text, file paths, register values, memory
contents, usernames, hostnames, IP addresses, or keystrokes. Predictions are
indexed by dynamic instruction position rather than source text. Logging is
local and session-memory-only until the user explicitly chooses an export file;
the export overwrites that selected file with the current JSONL contents.
