# Dependency licence review - status

**Status: NOT COMPLETE. This is an engineering aid, not legal advice.**

Project licence: Apache-2.0 (owner decision, 3 Dec 2026). `LICENSE` and `NOTICE` are in the repository root.

## Evidence
The release audit (`.github/workflows/release-audit.yml`) resolves the release runtime classpath of `:app` and `:core` and writes `DEPENDENCY_LICENSES.csv` to the `release-audit` artifact. It reads a licence only from the artifact's own POM (or a parent POM in the Gradle cache), never from the artifact name. Last run seen (3 Dec 2026): 280 dependencies, **22 flagged for manual review** (no licence declared, or a copyleft, proprietary or non-standard wording). The CSV itself was not in the files reviewed for this step, so those 22 are **not yet identified here**.

## Points to check from the build files (not from the CSV)
These come from reading the Gradle files; the licence of each must be confirmed in the CSV or the upstream POM before release.
* `com.itextpdf:itext7-core` is declared as `androidTestImplementation` only (fixture generation in one test). It is not on the release classpath, so it is not shipped. iText 7 is published under the AGPL; keep it out of every non-test configuration.
* Google Play services (ads, nearby), Play review and ML Kit text recognition are distributed under their own Google terms, not an open-source licence. They are used as binary dependencies, not copied into this repository.
* Native or bundled-binary libraries (`tess-two`, OpenCV) need their licence and any bundled model or data files confirmed.
* The `:ads` module integrates an ad SDK: its terms apply to the shipped app regardless of the project licence.

## To finish the review
1. Open `DEPENDENCY_LICENSES.csv` from the latest `release-audit` artifact and resolve each of the 22 flagged rows (confirm the real licence upstream, then record it here).
2. Decide whether the app needs an in-app "Open source licences" screen (many licences, including Apache-2.0, require the notice to travel with the binary).
3. Add per-file headers only if you want them; Apache-2.0 does not require them.
