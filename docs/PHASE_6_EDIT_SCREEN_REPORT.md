# PHASE 6 - EDIT PDF SCREEN (first slice)

**Status: written, NOT compiled, NOT run (BUILD NOT RUN - ENVIRONMENT BLOCKED).** The sandbox has no Gradle, Kotlin compiler or Android SDK. Done here: pure ASCII, brace/parenthesis balance, XML well-formedness, and a hand check of every number in the new JVM test. Everything else needs CI.

## What it is
The `:pdfedit` engine (add text, add picture, move/resize/delete a picture that is already in the PDF, undo/redo, verified atomic save) was never reachable from the app. This adds the first screen for it, under **Tools > Edit PDF** (route `edit_pdf`).

* Choose a PDF. It is copied into the cache; the original is never opened for writing. Password-protected files are refused with a message (the engine does not support them).
* The page is shown as a picture. Every change is replayed on the untouched copy by the engine and the picture is rebuilt from the result, so what you see is what the saved file contains (PdfRenderer draws it).
* **Add text**: text, size (4-200 pt), bold, one of four colours (black, red, blue, green); then tap where the first line starts. Font: the bundled Liberation Sans.
* **Add picture**: any picture the system can read (JPEG and PNG are used as they are, other formats are converted to PNG; limit 25 MB); then tap where it goes. It is placed 40% of the page width wide, aspect ratio kept, kept inside the page.
* **Existing pictures**: tap one to select it (outline shown). Then **Move** (tap the new centre), **Bigger / Smaller** (25% steps, about the centre), **Delete**. The topmost picture under the tap is chosen.
* Undo / Redo, page navigation, **Save as a new file** (system "create document" dialog; suggested name `<name>-edited.pdf`). If copying to the destination fails, the half-written destination is deleted (best effort).
* Digitally signed or certified files show a banner: saving makes the signature invalid / may be flagged.
* Leaving with unsaved edits asks first. An operation the engine cannot produce is taken back and a message is shown.

## Files
New: `app/src/main/java/com/propdfeditor/ui/edit/EditGeometry.kt` (pure helpers), `.../EditViewModel.kt`, `.../EditScreen.kt`, `app/src/main/res/values/strings_edit.xml`, `app/src/test/java/com/propdfeditor/ui/edit/EditGeometryTest.kt` (11 JVM tests), this report.
Changed: `AppNavigation.kt` (route + import), `ToolsHubScreen.kt` (new "Edit PDF" tile, new parameter `onNavigateToEditPdf`), `docs/PDFEDIT_FILE_MANIFEST.txt`.
Engine (`:pdfedit`) unchanged.

## Matrix
| Known working (earlier CI) | Known failing | Untested |
|---|---|---|
| Engine operations, verification and atomic save (`:pdfedit` tests, CI green); Compare, Convert screens | nothing known | **Everything new**: compile of the three new files; the 11 `EditGeometryTest` tests; the whole screen on a device (open, preview, place text, place picture, select/move/resize/delete, undo/redo, save, signed-file banner, unsaved-edits dialog); large PDFs (preview is rebuilt after every edit, so it gets slower with file size); TalkBack |

## Known limits (by design of this slice)
* You cannot select or move a picture you added in this session; use Undo and add it again. Only pictures that were already in the PDF can be selected.
* Existing text cannot be edited (the engine does not support it). Inline pictures and pictures inside form drawings are listed as "cannot be moved" and are not selectable.
* Placement is by tap, no dragging and no pinch zoom, so precision is limited to the on-screen page size. Text and picture positions cannot be adjusted after placing except by undo and redo, or (pictures that were already there) Move.
* The page picture is for sighted use; the controls and messages are text, but tapping a point on the page has no screen-reader alternative yet.
* Saving always makes a new file; there is no "overwrite the original".
* One preview resolution (up to 1200 x 3000 px); fine detail is not visible when zoomed.

## Next
Send the CI logs. The main risks are compile errors in `EditViewModel.kt` / `EditScreen.kt` and the `EditGeometryTest` numbers. After that: dragging and pinch zoom, selecting added items, and a device test for the save path.
