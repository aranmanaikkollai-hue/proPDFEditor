#!/usr/bin/env python3
"""Independent check of the app's PDF comparison against Poppler and difflib (Phase 5).

Usage:  verify_compare.py <compare-verify dir> [--json report.json] [--min-entries N]

The folder is written by PdfCompareInstrumentedTest.exportVerificationSet(): manifest.json plus one folder per pair with
a.pdf, b.pdf and the app's result.json. Nothing here uses the app's code. For every pair it checks:
  * the page pairing equals the one the pair was constructed to have (inserted, removed, rewritten pages);
  * total words added and removed equal a difflib word diff of the pdftotext text of the whole documents (small tolerance);
  * for each paired page, the share of changed pixels and the box around the changes agree with a pdftoppm render of both
    pages compared the same way (same dpi, same threshold, missing area counts as white paper);
  * a page is reported identical only when Poppler also sees no word and no pixel change and the page size is equal.
Exit status 1 when any check fails.
"""
import argparse
import difflib
import json
import os
import re
import subprocess
import sys
import tempfile
import glob
import unicodedata

from PIL import Image, ImageChops

WORD_TOLERANCE_ABS = 2
WORD_TOLERANCE_REL = 0.03
ZERO_PERCENT = 0.05          # Poppler must see at most this share of changed pixels where the app saw none
MIN_IOU = 0.3                # overlap of the two change boxes where both exist


class Result:
    def __init__(self):
        self.failures = []
        self.notes = []

    def fail(self, where, message):
        self.failures.append("%s: %s" % (where, message))

    def note(self, where, message):
        self.notes.append("%s: %s" % (where, message))


def run(cmd):
    return subprocess.run(cmd, capture_output=True)


def words(pdf):
    out = run(["pdftotext", "-enc", "UTF-8", pdf, "-"]).stdout.decode("utf-8", "replace")
    return unicodedata.normalize("NFKC", out).split()


def page_words(pdf, page):
    out = run(["pdftotext", "-enc", "UTF-8", "-f", str(page), "-l", str(page), pdf, "-"]).stdout.decode("utf-8", "replace")
    return unicodedata.normalize("NFKC", out).split()


def diff_counts(a, b):
    added = removed = 0
    for tag, i1, i2, j1, j2 in difflib.SequenceMatcher(None, a, b, autojunk=False).get_opcodes():
        if tag in ("replace", "delete"):
            removed += i2 - i1
        if tag in ("replace", "insert"):
            added += j2 - j1
    return added, removed


def render_gray(pdf, page, dpi):
    tmp = tempfile.mkdtemp(prefix="vcmp-")
    prefix = os.path.join(tmp, "p")
    run(["pdftoppm", "-png", "-gray", "-cropbox", "-r", str(dpi), "-f", str(page), "-l", str(page), pdf, prefix])
    found = sorted(glob.glob(prefix + "-*.png"))
    if not found:
        return None
    return Image.open(found[0]).convert("L")


def pdfinfo_size(pdf, page):
    text = run(["pdfinfo", "-f", str(page), "-l", str(page), "-box", pdf]).stdout.decode("utf-8", "replace")
    m = re.search(r"Page\s+%d size:\s+([\d.]+) x ([\d.]+) pts" % page, text)
    return (float(m.group(1)), float(m.group(2))) if m else None


def changed(a_img, b_img, threshold):
    w, h = max(a_img.width, b_img.width), max(a_img.height, b_img.height)
    ca = Image.new("L", (w, h), 255)
    cb = Image.new("L", (w, h), 255)
    ca.paste(a_img, (0, 0))
    cb.paste(b_img, (0, 0))
    mask = ImageChops.difference(ca, cb).point(lambda v: 255 if v > threshold else 0)
    n = mask.histogram()[255]
    return 100.0 * n / (w * h), mask.getbbox()


def iou(b1, b2):
    ix0, iy0 = max(b1[0], b2[0]), max(b1[1], b2[1])
    ix1, iy1 = min(b1[2], b2[2]), min(b1[3], b2[3])
    inter = max(0, ix1 - ix0) * max(0, iy1 - iy0)
    union = (b1[2] - b1[0]) * (b1[3] - b1[1]) + (b2[2] - b2[0]) * (b2[3] - b2[1]) - inter
    return inter / union if union else 1.0


def check_entry(res, e, folder):
    eid = e["id"]
    a_pdf, b_pdf = os.path.join(folder, "a.pdf"), os.path.join(folder, "b.pdf")
    rp = os.path.join(folder, "result.json")
    if not (os.path.isfile(a_pdf) and os.path.isfile(b_pdf) and os.path.isfile(rp)):
        res.fail(eid, "a.pdf, b.pdf or result.json missing")
        return
    r = json.load(open(rp, encoding="utf-8"))
    pairs = r["pairs"]
    got = [[p["a"], p["b"]] for p in pairs]
    want = e["expect_pairs"]
    if got != want:
        res.fail(eid, "page pairing %s, expected %s" % (got, want))
        return

    # words
    wa, wb = words(a_pdf), words(b_pdf)
    added, removed = diff_counts(wa, wb)
    for label, app, ref in (("added", r["words_added"], added), ("removed", r["words_removed"], removed)):
        if abs(app - ref) > max(WORD_TOLERANCE_ABS, WORD_TOLERANCE_REL * max(ref, 1)):
            res.fail(eid, "words %s: app says %d, difflib on pdftotext says %d" % (label, app, ref))

    dpi, threshold = int(r["dpi"]), int(r["threshold"])
    for p in pairs:
        if p["a"] is None or p["b"] is None:
            continue
        pid = "%s page A%d/B%d" % (eid, p["a"] + 1, p["b"] + 1)
        ia, ib = render_gray(a_pdf, p["a"] + 1, dpi), render_gray(b_pdf, p["b"] + 1, dpi)
        if ia is None or ib is None:
            res.fail(pid, "Poppler could not render the page")
            continue
        pct, box = changed(ia, ib, threshold)
        app_pct = p["percent"]
        sa, sb = pdfinfo_size(a_pdf, p["a"] + 1), pdfinfo_size(b_pdf, p["b"] + 1)
        size_differs = bool(sa and sb and (abs(sa[0] - sb[0]) > 1 or abs(sa[1] - sb[1]) > 1))
        if bool(p["size_differs"]) != size_differs:
            res.fail(pid, "size differs: app %s, Poppler %s (%s vs %s)" % (p["size_differs"], size_differs, sa, sb))
        pw_a, pw_b = page_words(a_pdf, p["a"] + 1), page_words(b_pdf, p["b"] + 1)
        pa, pr = diff_counts(pw_a, pw_b)
        py_identical = pct <= ZERO_PERCENT and pa == 0 and pr == 0 and not size_differs
        if app_pct == 0.0:
            if pct > ZERO_PERCENT:
                res.fail(pid, "app saw no pixel change, Poppler sees %.2f%%" % pct)
        else:
            if pct <= 0.0:
                res.fail(pid, "app saw %.2f%% changed pixels, Poppler sees none" % app_pct)
            elif p["bbox"] and box:
                value = iou(p["bbox"], box)
                if value < MIN_IOU:
                    res.fail(pid, "change boxes disagree: app %s, Poppler %s (overlap %.2f)" % (p["bbox"], box, value))
        if bool(p["identical"]) and not py_identical:
            res.fail(pid, "app calls the page identical, Poppler/difflib see a change (%.2f%%, +%d/-%d words)" % (pct, pa, pr))
        if not p["identical"] and py_identical:
            res.fail(pid, "app calls the page changed, Poppler/difflib see none")
        res.note(pid, "ok (app %.2f%%, Poppler %.2f%%, identical=%s)" % (app_pct, pct, p["identical"]))


def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument("verify_dir")
    ap.add_argument("--json")
    ap.add_argument("--min-entries", type=int, default=1)
    args = ap.parse_args(argv)
    mp = os.path.join(args.verify_dir, "manifest.json")
    if not os.path.isfile(mp):
        print("FAIL: no manifest.json in %s" % args.verify_dir)
        return 1
    entries = json.load(open(mp, encoding="utf-8"))["entries"]
    res = Result()
    if len(entries) < args.min_entries:
        res.fail("manifest", "only %d entries, expected at least %d" % (len(entries), args.min_entries))
    for e in entries:
        check_entry(res, e, os.path.join(args.verify_dir, e["id"]))
    for n in res.notes:
        print("  " + n)
    print("")
    print("%d pair(s) checked, %d failure(s)" % (len(entries), len(res.failures)))
    for f in res.failures:
        print("FAIL " + f)
    if args.json:
        json.dump({"entries": len(entries), "failures": res.failures, "notes": res.notes}, open(args.json, "w"), indent=2)
    return 1 if res.failures else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
