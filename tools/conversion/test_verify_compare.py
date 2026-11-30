#!/usr/bin/env python3
"""Self-test of verify_compare.py: faithful results pass, and each kind of wrong result is caught.

Needs poppler-utils, reportlab and pillow. Run: python3 -m unittest tools/conversion/test_verify_compare.py
"""
import copy
import io
import json
import os
import shutil
import sys
import tempfile
import unittest

from reportlab.pdfgen import canvas

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import verify_compare as vcmp  # noqa: E402

TEXTS = [
    ["Alpha page marker ALPHA-7731", "The first page talks about rivers and mountains in a quiet valley"],
    ["Bravo page marker BRAVO-4410", "The second page describes a market square with many stalls and traders"],
    ["Charlie page marker CHARLIE-9082", "The third page ends the story with a long journey home by train"],
]


def make_pdf(path, pages, sizes=None):
    c = None
    for i, lines in enumerate(pages):
        size = (sizes[i] if sizes else (595, 842))
        if c is None:
            c = canvas.Canvas(path, pagesize=size)
        c.setPageSize(size)
        c.setFont("Helvetica", 14)
        y = size[1] - 100
        for line in lines:
            c.drawString(72, y, line)
            y -= 24
        c.rect(72, 150, 200, 80, fill=0)
        c.showPage()
    c.save()


class CompareVerifierTest(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp(prefix="vcmpt-")
        self.entries = []

    def tearDown(self):
        shutil.rmtree(self.root, ignore_errors=True)

    def build(self, eid, pages_a, pages_b, expect, sizes_a=None, sizes_b=None, dpi=72, threshold=24):
        folder = os.path.join(self.root, eid)
        os.makedirs(folder)
        make_pdf(os.path.join(folder, "a.pdf"), pages_a, sizes_a)
        make_pdf(os.path.join(folder, "b.pdf"), pages_b, sizes_b)
        a_pdf, b_pdf = os.path.join(folder, "a.pdf"), os.path.join(folder, "b.pdf")
        wa, wb = vcmp.words(a_pdf), vcmp.words(b_pdf)
        added, removed = vcmp.diff_counts(wa, wb)
        pairs = []
        for a, b in expect:
            if a is None or b is None:
                pairs.append({"a": a, "b": b, "words_added": 0, "words_removed": 0, "percent": None, "bbox": None,
                              "size_differs": False, "identical": False})
                continue
            ia, ib = vcmp.render_gray(a_pdf, a + 1, dpi), vcmp.render_gray(b_pdf, b + 1, dpi)
            pct, box = vcmp.changed(ia, ib, threshold)
            sa, sb = vcmp.pdfinfo_size(a_pdf, a + 1), vcmp.pdfinfo_size(b_pdf, b + 1)
            sd = abs(sa[0] - sb[0]) > 1 or abs(sa[1] - sb[1]) > 1
            pa, pr = vcmp.diff_counts(vcmp.page_words(a_pdf, a + 1), vcmp.page_words(b_pdf, b + 1))
            pairs.append({"a": a, "b": b, "words_added": pa, "words_removed": pr, "percent": pct,
                          "bbox": list(box) if box else None, "size_differs": sd,
                          "identical": pct <= 0.0 and pa == 0 and pr == 0 and not sd})
        json.dump({"pages_a": len(pages_a), "pages_b": len(pages_b), "dpi": dpi, "threshold": threshold,
                   "words_added": added, "words_removed": removed, "pairs": pairs},
                  open(os.path.join(folder, "result.json"), "w"))
        self.entries.append({"id": eid, "expect_pairs": [list(p) for p in expect]})
        return folder

    def mutate(self, folder, fn):
        p = os.path.join(folder, "result.json")
        r = json.load(open(p))
        fn(r)
        json.dump(r, open(p, "w"))

    def verify(self):
        json.dump({"version": 1, "entries": self.entries}, open(os.path.join(self.root, "manifest.json"), "w"))
        return vcmp.main([self.root])

    def expect_failure(self, fragment):
        buf = io.StringIO()
        old = sys.stdout
        sys.stdout = buf
        try:
            code = self.verify()
        finally:
            sys.stdout = old
        self.assertEqual(1, code, buf.getvalue())
        self.assertIn(fragment, buf.getvalue())

    # --- constructed pairs ------------------------------------------------------------------------------------
    def added(self):
        pages = copy.deepcopy(TEXTS)
        pages[1] = pages[1] + ["INSERTED-WORD ZEBRA"]
        return pages

    def test_faithful_results_pass(self):
        self.build("same", TEXTS, TEXTS, [(0, 0), (1, 1), (2, 2)])
        self.build("added", TEXTS, self.added(), [(0, 0), (1, 1), (2, 2)])
        self.build("removed", TEXTS, [TEXTS[0], TEXTS[2]], [(0, 0), (1, None), (2, 1)])
        self.build("inserted", TEXTS, [TEXTS[0], ["Brand new page with words nobody has seen before today"], TEXTS[1], TEXTS[2]],
                   [(0, 0), (None, 1), (1, 2), (2, 3)])
        self.build("size", TEXTS, TEXTS, [(0, 0), (1, 1), (2, 2)], sizes_b=[(400, 600), (595, 842), (595, 842)])
        self.assertEqual(0, self.verify())

    def test_wrong_pairing_is_caught(self):
        folder = self.build("removed", TEXTS, [TEXTS[0], TEXTS[2]], [(0, 0), (1, None), (2, 1)])

        def shifted(r):
            r["pairs"][1].update(a=1, b=1)
            r["pairs"][2].update(a=2, b=None)

        self.mutate(folder, shifted)
        self.expect_failure("page pairing")

    def test_wrong_word_totals_are_caught(self):
        folder = self.build("added", TEXTS, self.added(), [(0, 0), (1, 1), (2, 2)])
        self.mutate(folder, lambda r: r.update(words_added=r["words_added"] + 10))
        self.expect_failure("words added")

    def test_missed_visual_change_is_caught(self):
        folder = self.build("added", TEXTS, self.added(), [(0, 0), (1, 1), (2, 2)])
        def zero(r):
            r["pairs"][1]["percent"] = 0.0
            r["pairs"][1]["bbox"] = None
        self.mutate(folder, zero)
        self.expect_failure("app saw no pixel change")

    def test_invented_visual_change_is_caught(self):
        folder = self.build("same", TEXTS, TEXTS, [(0, 0), (1, 1), (2, 2)])
        def invent(r):
            r["pairs"][0]["percent"] = 3.0
            r["pairs"][0]["bbox"] = [10, 10, 100, 100]
            r["pairs"][0]["identical"] = False
        self.mutate(folder, invent)
        self.expect_failure("Poppler sees none")

    def test_change_box_in_the_wrong_place_is_caught(self):
        folder = self.build("added", TEXTS, self.added(), [(0, 0), (1, 1), (2, 2)])
        self.mutate(folder, lambda r: r["pairs"][1].update(bbox=[500, 700, 590, 830]))
        self.expect_failure("change boxes disagree")

    def test_changed_page_called_identical_is_caught(self):
        folder = self.build("added", TEXTS, self.added(), [(0, 0), (1, 1), (2, 2)])
        self.mutate(folder, lambda r: r["pairs"][1].update(identical=True))
        self.expect_failure("app calls the page identical")

    def test_identical_page_called_changed_is_caught(self):
        folder = self.build("same", TEXTS, TEXTS, [(0, 0), (1, 1), (2, 2)])
        self.mutate(folder, lambda r: r["pairs"][0].update(identical=False))
        self.expect_failure("app calls the page changed")

    def test_missed_size_difference_is_caught(self):
        folder = self.build("size", TEXTS, TEXTS, [(0, 0), (1, 1), (2, 2)], sizes_b=[(400, 600), (595, 842), (595, 842)])
        self.mutate(folder, lambda r: r["pairs"][0].update(size_differs=False))
        self.expect_failure("size differs")

    def test_missing_files_are_caught(self):
        folder = self.build("same", TEXTS, TEXTS, [(0, 0), (1, 1), (2, 2)])
        os.remove(os.path.join(folder, "b.pdf"))
        self.expect_failure("missing")


if __name__ == "__main__":
    unittest.main()
