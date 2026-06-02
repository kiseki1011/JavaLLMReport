> [!WARNING]
> **This github action is fully vibe-coded!!**
> <br>
> **I do not understand what the code does under the hood or if it has any problems. -.-;;**


# JavaLLMReport

A GitHub Action that scans your Java source for an `@LLMGenerated` annotation and posts a
report on every pull request: a count of each `evaluation`/`involvement` value and a
per-element table showing **where** each annotation sits (class / method / constructor) and
**what** it contains.

> **Why parse source instead of using reflection?** `@LLMGenerated` is declared
> `@Retention(RetentionPolicy.SOURCE)`, so the compiler erases it — it never reaches the
> `.class` files and is invisible to reflection or bytecode tools. The only robust way to
> read it is to parse the `.java` source into an AST, which is exactly what this action does
> (using [JavaParser](https://github.com/javaparser/javaparser)). No compile, no classpath,
> no project dependencies required.

## 1. Define the annotation in your project

This action reads the annotation **by name from source**, so it does *not* ship the type —
add these to the project you want to scan (any package is fine):

```java
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR})
public @interface LLMGenerated {
    LLMInvolvement llmInvolvement();
    Evaluation evaluation() default Evaluation.NOT_REVIEWED;
    String evaluationReason() default "";
    String generatedAt() default "";
    String model() default "";
    String agentName() default "";
    String reviewedBy() default "";
    String reviewedAt() default "";
}

public enum LLMInvolvement { ASSISTED, VIBE_CODED }

public enum Evaluation {
    APPROVED, ACCEPTABLE, NEEDS_REFACTOR,
    PERFORMANCE_PROBLEM, SECURITY_PROBLEM, NOT_REVIEWED
}
```

Then annotate code:

```java
@LLMGenerated(
    llmInvolvement = LLMInvolvement.VIBE_CODED,
    evaluation = Evaluation.SECURITY_PROBLEM,
    evaluationReason = "Builds SQL via string concatenation")
public String find(String userInput) { ... }
```

> The scanner applies the annotation's declared defaults itself, so an omitted `evaluation`
> (and bare `@LLMGenerated`) is counted as `NOT_REVIEWED`. Enum values written either
> qualified (`Evaluation.APPROVED`) or statically imported (`APPROVED`) are both read.

## 2. Add the workflow

Copy [`examples/llm-report.yml`](examples/llm-report.yml) into your repo as
`.github/workflows/llm-report.yml`:

```yaml
name: LLM Report
on:
  pull_request:
permissions:
  contents: read
  pull-requests: write
jobs:
  llm-report:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
        with:
          fetch-depth: 0          # enables the "🆕 new in PR" badge
      - uses: kiseki1011/JavaLLMReport@v1
        with:
          scan-path: src/main/java
          fail-on: SECURITY_PROBLEM   # optional
```

## 3. Inputs

| Input | Default | Description |
|:--|:--|:--|
| `scan-path` | `.` | Directory to scan (repo-relative). Use a multi-line value for several paths. |
| `include-tests` | `false` | Also scan sources under `src/test/`. |
| `fail-on` | `NONE` | Comma-separated `Evaluation` values that fail the build, e.g. `SECURITY_PROBLEM,PERFORMANCE_PROBLEM`. |
| `comment` | `true` | Create/update the sticky PR comment (PR events only). |
| `report-out` | `llm-report.md` | Path of the generated markdown file. |
| `title` | `🤖 LLM-Generated Code Report` | Report heading. |
| `java-version` | `21` | JDK used to run the scanner. |
| `github-token` | `${{ github.token }}` | Token used to post the comment (needs `pull-requests: write`). |

## 4. Outputs

| Output | Description |
|:--|:--|
| `report-path` | Path to the generated markdown report. |
| `total-count` | Total `@LLMGenerated` elements found. |
| `problem-count` | `NEEDS_REFACTOR` + `PERFORMANCE_PROBLEM` + `SECURITY_PROBLEM`. |
| `security-count` | `SECURITY_PROBLEM` findings. |
| `not-reviewed-count` | `NOT_REVIEWED` findings. |
| `failing-count` | Findings matching `fail-on`. |

The **full** report is always written to the run's **Job Summary** (which has a much larger
size budget than a PR comment); the PR comment is trimmed to fit GitHub's 65,536-character
limit, collapsing detail into a `<details>` block.

## 5. What the report looks like

> ## 🤖 LLM-Generated Code Report
> Scanned **8** `@LLMGenerated` elements in `src/main/java` at `abc1234`. 🆕 **2** of them are in files changed by this PR.
>
> ### Evaluation summary _(rows abbreviated; the real table lists all six values and sums to the total)_
> | | Evaluation | Count |
> |:-:|:--|--:|
> | 🔴 | SECURITY_PROBLEM | 1 |
> | 🟢 | APPROVED | 2 |
> | ⚪ | NOT_REVIEWED | 2 |
> | | **Total** | **8** |
>
> <details><summary><b>Detailed findings (8)</b></summary> … per-file tables with blob links … </details>

## 6. Scanning behaviour

- **Full-tree scan** of `scan-path` by default — *all* annotated code is counted, not just
  changed files. The PR's changed files only add a 🆕 badge (they never filter the counts).
- `build/`, `target/`, `out/`, `bin/`, `.gradle/`, `.git/`, `.idea/`, `.settings/`, `.mvn/`,
  `node_modules/`, `generated/` and `generated-sources/` directories are skipped (whole-segment
  match, so a real package such as `generatedreports` is kept). `src/test/` is skipped unless
  `include-tests: true`.
- Records (incl. compact constructors), enums, annotation types and nested types are handled.

## 7. Security — fork pull requests

On a `pull_request` event from a **fork**, `GITHUB_TOKEN` is read-only and the comment step
cannot post; the action logs a warning and still writes the full report to the Job Summary.
**Do not** "fix" this by switching to `pull_request_target` with a checkout of the PR head —
running fork code with a write token is the classic
[pwn-request](https://securitylab.github.com/resources/github-actions-preventing-pwn-requests/)
vulnerability.

For comments on fork PRs, use the **two-workflow pattern** — an unprivileged `pull_request`
job produces the report as an artifact, and a privileged `workflow_run` job posts it:

```yaml
# .github/workflows/llm-report.yml  (UNPRIVILEGED: builds the report, no secrets)
name: LLM Report
on: { pull_request: {} }
permissions: { contents: read }
jobs:
  scan:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
        with: { fetch-depth: 0 }
      - uses: kiseki1011/JavaLLMReport@v1
        with:
          scan-path: src/main/java
          comment: 'false'        # don't try to comment here
      - run: echo "${{ github.event.pull_request.number }}" > pr-number.txt
      - uses: actions/upload-artifact@v4
        with:
          name: llm-report
          path: |
            llm-report.md
            pr-number.txt
---
# .github/workflows/llm-report-comment.yml  (PRIVILEGED: posts, never runs fork code)
name: LLM Report Comment
on:
  workflow_run:
    workflows: [ "LLM Report" ]
    types: [ completed ]
permissions:
  pull-requests: write
  actions: read              # required to download an artifact from another run
jobs:
  comment:
    if: github.event.workflow_run.event == 'pull_request'
    runs-on: ubuntu-latest
    steps:
      - uses: actions/download-artifact@v4
        with:
          name: llm-report
          run-id: ${{ github.event.workflow_run.id }}
          github-token: ${{ secrets.GITHUB_TOKEN }}
      - id: pr
        run: echo "number=$(cat pr-number.txt)" >> "$GITHUB_OUTPUT"
      - uses: marocchino/sticky-pull-request-comment@v3   # pin to a commit SHA in real use
        with:
          header: llm-report
          number: ${{ steps.pr.outputs.number }}
          path: llm-report.md
```

> **Supply chain:** pin third-party actions (like `marocchino/...` running in the privileged
> job above) to a full commit SHA — e.g. `marocchino/sticky-pull-request-comment@<sha> # v3` —
> since a mutable tag can be force-moved by a compromised maintainer.

## 8. Develop / build from source

```bash
./gradlew test          # run unit tests
./gradlew fatJar        # build build/libs/JavaLLMReport-<ver>-all.jar
./gradlew updateDist    # rebuild and refresh dist/scanner-all.jar (commit this)
```

The action runs a prebuilt fat jar committed at [`dist/scanner-all.jar`](dist/) (the same
pattern JavaScript actions use for `dist/`). Maintainers must run `./gradlew updateDist` and
commit the result before tagging a release.

Run the scanner directly:

```bash
java -jar dist/scanner-all.jar --scan-path src/main/java --fail-on SECURITY_PROBLEM
# --help for all options
```

## License

MIT — see [LICENSE](LICENSE).
