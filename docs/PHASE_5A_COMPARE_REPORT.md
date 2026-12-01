# PHASE 5a - COMPARE PDFs (engine and independent verification)

**CI status: compiled, 136 JVM tests and 315 of 316 device tests passed; two findings fixed below (not yet re-run).** The Python verifier and its self-test were run here.
There is no screen yet (Phase 5b). The Tools hub still shows "Compare" as coming soon. The licence and notices step comes after 5b and needs your decision first.

## Audit
Compare did not exist anywhere in the repo (no engine, no screen, only the "coming soon" card in the Tools hub). Everything here is new, in `:pdfedit`, package `compare`.

## What was built
* **Words**: PDFBox text per page, split into words after Unicode normalisation (ligatures and full-width letters compare equal), then a **minimal word diff** (Myers' algorithm). The algorithm was first written and tested in Python against a brute-force longest-common-subsequence on 3000 random cases (always minimal, always reproduces the second text), then transcribed.
* **Pages**: pages of A and B are **matched by content** (Jaccard similarity of word sets, weighted longest-common-subsequence, matched pages must be at least 50% alike). An inserted or removed page does not shift the rest; a page that was rewritten is shown as a changed page, not as a removal plus an addition. Documents without text (scans) are matched by position.
* **Pictures**: both pages are rendered with the platform `PdfRenderer` (72 dpi by default, under a mutex), converted to gray and compared pixel by pixel (changed when the gray differs by more than 24). Reports the share of changed pixels, the **regions of change** (tight boxes, nearby changes joined) and whether the page size differs. A smaller page counts its missing area as white paper. `renderDiffBitmap` makes a picture: ink only in A red, ink only in B green, the rest light gray.
* **Result**: per row: page of A, page of B, words added/removed/unchanged (with the first 200 words of each), pixel change, regions, size difference, "identical" (no word, no pixel, same size). Totals and warnings (page counts differ, no text layer, text extraction not permitted, which is then compared visually only). `CompareReport.format` writes a plain-text report.
* Passwords: wrong or missing password raises `CompareException` naming **which** document (A or B). Decrypted temporary copies are always deleted. Inputs are only read; cancellation is supported.

## Tests (none run)
* JVM, 32: `TextDiffTest` (9, including a 2500-case minimality and reconstruction check and a 5000-word speed case), `PageAlignerTest` (9), `VisualDiffTest` (9), `CompareReportTest` (5).
* Device, 14, `PdfCompareInstrumentedTest`: copy is identical; an added word is found on that page only (with its words and a region); a removed page, an inserted page and a rewritten page keep the others aligned; a changed page size; passwords (required, wrong for B, right); owner-restricted file compared visually; scanned file; the difference picture shows green for added ink; the text report; text-only and picture-only modes; cancellation.
* Against Poppler (CI, informational until proven): `exportVerificationSet()` writes 6 pairs (identical, added word, removed page, inserted page, rewritten page, page size) with the app's results. `tools/conversion/verify_compare.py` re-derives them: the pairing must equal the constructed one; word totals must equal a `difflib` diff of `pdftotext` output of the whole documents (small tolerance); per page the changed-pixel share and the change box must agree with a `pdftoppm` render compared the same way; "identical" must agree. Its self-test (10 tests, run here and in CI) passes faithful results and catches wrong pairing, word totals, missed or invented changes, misplaced boxes, wrong identical flags and a missed size difference.

## Known limits
* Visual comparison is exact pixels at one resolution; slightly shifted or re-flowed text shows as changed. Text comparison ignores layout and formatting (colour, font) changes; the picture comparison sees them.
* Pages with almost identical text (for example repeated templates) can be matched to the wrong twin.
* Very different texts (more than 2000 word edits on one page) are reported as one replacement ("truncated").
* No OCR: scanned pages are compared by picture only.
* PdfRenderer and Poppler render slightly differently, so the verifier checks agreement (same pages changed, boxes overlap at least 30%), not exact percentages.

## CI result for 5a (commit 2b9b0d7... run after the first push) and the two fixes
* Compiled. JVM tests: pdfedit 136 (104 + 32 new), app 147, core 25, viewer 37 - 0 failures. Device: app 316 (14 new), 1 failure (below), core 62, viewer 22.
* Poppler/difflib comparison of the 6 exported pairs: 5 passed (identical, added word, removed page, inserted page, rewritten page: pairing, word totals, change boxes and identical flags all agreed). One reported a difference.
* **Finding 1 (app, fixed):** in the changed-page-size pair `pdftotext` saw 18 words removed (the smaller page cuts them off) while the app saw 0, because PDFBox extracts text outside the CropBox. The comparer now ignores text positions outside the visible page (`VisibleTextStripper`), like a viewer and Poppler; a device assertion checks that cut-off words count as removed.
* **Finding 2 (test, fixed):** `theDifferencePictureShowsRedAndGreenInk` assumed Letter size; the corpus page is A4 (595 x 842).
* Not yet re-run in CI: both fixes. Release lint for this commit was not part of the upload I read.

## Matrix
| Known Working | Known Failing | Untested |
|---|---|---|
| Phase 4 on CI; the Myers diff and the page alignment logic (Python prototypes tested); the verifier and its 10-test self-test (run here) | Nothing known | All Phase 5a Kotlin (compilation, 32 JVM and 14 device tests), the Poppler comparison of the 6 exported pairs on CI |

## Files
New: `pdfedit/src/main/java/com/propdf/pdfedit/compare/{TextDiff,PageAligner,VisualDiff,CompareModels,CompareReport,PdfComparer}.kt`;
`pdfedit/src/test/java/com/propdf/pdfedit/{TextDiffTest,PageAlignerTest,VisualDiffTest,CompareReportTest}.kt`;
`app/src/androidTest/java/com/propdfeditor/pdfedit/PdfCompareInstrumentedTest.kt`; `tools/conversion/{verify_compare,test_verify_compare}.py`; this report.
Changed: `.github/workflows/android-tests.yml` (verification step handles `compare-verify`; verifier self-test step), `docs/PDFEDIT_FILE_MANIFEST.txt`. Moves/deletions: none.

## Next
5b: the Compare screen (pick two PDFs, progress, summary, per-page list, tap a page for the red/green difference picture, share the text report).
Then the licence and notices step: I will ask you which licence you want before writing anything.
