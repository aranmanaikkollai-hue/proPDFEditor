# PHASE 5b - COMPARE SCREEN, plus CI error clean-up

**Status: written, NOT compiled, NOT run (BUILD NOT RUN - ENVIRONMENT BLOCKED).** The sandbox has no Gradle or Android SDK. Checks done here: pure ASCII, brace and parenthesis balance, the Python validator run against the real CI output, the build-retry script run against a fake `gradlew`. Everything else needs CI.

## 1. What the uploaded CI runs showed (commit 480be1e / b8a594e, 3 Dec 2026)
| Job | Result | Cause | Action |
|---|---|---|---|
| sanity | OK | - | none |
| Unit tests (app) | 147 / 147 pass | - | none |
| Instrumented (app) | 316 run, 0 failures, 3 skipped | skips are the known Tamil-font assumes and one `ViewerFlowTest` (`navigateToTools_showsToolGrid`) | none; the 5a fixes (cut-off words, A4 page) are confirmed by this run |
| Signing (core, 18 device tests) | 18 / 18 pass | - | none |
| Signing validation (qpdf, pdfsig, pyHanko) | PASS 40, FAIL 0, NOT RUN 1 | the one NOT RUN was `pdfsig` "cert trust" on the deliberately **tampered** file: `pdfsig` prints no certificate verdict for a digest mismatch | now reported as **N/A** with the reason (see below) |
| Release audit | build OK, lint gate PASS, 0 errors, 900 warnings (was 839) | warnings are non-gating; not triaged in this step | none |
| **Build (android.yml)** | **FAILED in 24 s, before any code compiled** | `./gradlew ... --refresh-dependencies` made Maven Central answer `429 Too Many Requests`; the KSP plugin could not be resolved. **Not a code error.** | `--refresh-dependencies` removed; retry added (below) |
| **Text-editability analyzer** | **FAILED** | `tools/feasibility/corpus/` holds only a README, and the workflow did `exit 1` | an empty corpus now ends as a warning and "NOT RUN" report, exit 0 |

So the repository code had no failing test. The three red items were CI configuration.

## 2. CI fixes
* `.github/workflows/android.yml` - build step: no `--refresh-dependencies`. If the build fails **and** its log shows a dependency-download problem (429, "Could not resolve/GET/HEAD", plugin not found, "Failed to get resource") it waits 45 s, 90 s and tries again, at most 3 attempts. Any other failure (a compile error, a failing task) stops at once. Run here against a fake `gradlew`: 429 twice then success = exit 0 after 3 attempts; 429 forever = exit 1 after 3; compile error = exit 1 after 1.
* `.github/workflows/feasibility-analyzer.yml` - no PDFs in the corpus: `::warning::`, report text "NOT RUN", exit 0. The analysis itself is still unrun until PDFs are committed to `tools/feasibility/corpus/`.
* `tools/validation/validate_signing_spike.py` - new status **N/A** for "certificate trust of a signature whose digest already mismatches". Counted separately, never PASS. Run here against the real `spike-out` files with the real `pdfsig`: the tampered row is N/A, nothing else changed.

## 3. Compare screen (Phase 5b)
Reachable from **Tools > Compare** (route `compare`). The "coming soon" dialog was removed (nothing else used it).
* Pick PDF A and PDF B (system picker, read only), choose **Words** and/or **Page pictures** (at least one stays on), **Compare**.
* Progress bar with page count and **Cancel**.
* Result card: identical, or counts of identical / changed / only-in-A / only-in-B pages and words added / removed; notes for no text layer, text extraction not permitted, different page counts.
* One row per page pair. Changed rows show words, share of the page that differs and "page size differs", and **Show the differences**: full-screen red/green picture (red = only in A, green = only in B), pinch zoom 1x-6x, drag, Close.
* Password-protected file: asks for the password naming A or B; wrong password asks again. Unreadable file names A or B. Out of memory has its own message.
* **Share report**: the plain-text report is written to the share staging folder (`ShareStaging.newFile`, FileProvider, read permission only) and sent as `comparison-report.txt`. Never a broad folder.
* Inputs are only read. Work copies live in the cache and are deleted when the screen's ViewModel is cleared.

## 4. Files
New: `app/src/main/java/com/propdfeditor/ui/compare/CompareScreen.kt`, `docs/PHASE_5B_COMPARE_SCREEN_REPORT.md`.
Changed: `app/.../ui/navigation/AppNavigation.kt` (route + import), `app/.../ui/tools/ToolsHubScreen.kt` (`onNavigateToCompare`, dialog removed), `app/src/main/res/values/strings_compare.xml` (+ `compare_share_failed`), `.github/workflows/android.yml`, `.github/workflows/feasibility-analyzer.yml`, `tools/validation/validate_signing_spike.py`, `docs/PDFEDIT_FILE_MANIFEST.txt`.
Already in your repo and unchanged: `CompareViewModel.kt`, the whole `:pdfedit` compare package. Moves and deletions: none.

## 5. Matrix
| Known working (CI, this run) | Known failing | Untested |
|---|---|---|
| App unit 147, instrumented 316 (0 failures), core signing 18/18, signing validators 40 pass, release build + lint gate | Nothing in code. Previously failing 5a items are fixed | **Compare screen compile and behaviour** (new, never built), the 5b ViewModel has no test yet, TalkBack use of the zoom picture (pinch only; a page-by-page text report is the accessible route), the retry loop on real GitHub, release-lint warning increase 839 to 900 |

## 6. Known limits
* The picture zoom is gesture-only. Screen-reader users get the text rows and the shared report instead.
* The Tools-hub instrumented UI test that was skipped (`navigateToTools_showsToolGrid`) is skipped for a reason not shown in the XML; look at it before relying on tool-grid coverage.
* Compare itself is bounded by 5a's limits (exact pixels at one resolution, no OCR, near-identical template pages can pair wrongly).

## 7. Next
1. Apply the zip, run CI, send the logs. Expect: compile of `CompareScreen.kt` is the main risk.
2. Then the **licence and notices** step. I will ask which licence you want before writing any LICENSE or NOTICE file.
