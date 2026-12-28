#!/usr/bin/env python3
"""Generate test PDFs for the URF print-service project (dev/validation only)."""
import os
from reportlab.lib.pagesizes import A4, letter
from reportlab.lib.units import mm
from reportlab.pdfgen import canvas
from reportlab.lib import colors

HERE = os.path.dirname(os.path.abspath(__file__))


def text_page(path):
    c = canvas.Canvas(path, pagesize=A4)
    w, h = A4
    c.setFont("Helvetica-Bold", 28)
    c.drawString(20 * mm, h - 30 * mm, "URF print-service test page")
    c.setFont("Helvetica", 12)
    y = h - 45 * mm
    for i in range(1, 45):
        c.drawString(20 * mm, y, f"Line {i:02d}: The quick brown fox jumps over the lazy dog 0123456789")
        y -= 6 * mm
        if y < 20 * mm:
            break
    c.setFont("Helvetica-Oblique", 10)
    c.drawString(20 * mm, 15 * mm, "left-bottom reference mark")
    c.drawRightString(w - 20 * mm, 15 * mm, "right-bottom reference mark")
    c.showPage()
    c.save()


def color_page(path):
    c = canvas.Canvas(path, pagesize=A4)
    w, h = A4
    colors_ = [colors.black, colors.red, colors.green, colors.blue,
               colors.cyan, colors.magenta, colors.yellow, colors.white]
    bw = w / len(colors_)
    for i, col in enumerate(colors_):
        c.setFillColor(col)
        c.rect(i * bw, h * 0.5, bw, h * 0.25, fill=1, stroke=0)
    # grayscale ramp
    for i in range(256):
        g = i / 255.0
        c.setFillColorRGB(g, g, g)
        c.rect(20 * mm + i * (w - 40 * mm) / 256, h * 0.3, (w - 40 * mm) / 256 + 1, 20 * mm, fill=1, stroke=0)
    # RGB ramps
    for i in range(256):
        c.setFillColorRGB(i / 255.0, 0, 0)
        c.rect(20 * mm + i * (w - 40 * mm) / 256, h * 0.2, (w - 40 * mm) / 256 + 1, 8 * mm, fill=1, stroke=0)
        c.setFillColorRGB(0, i / 255.0, 0)
        c.rect(20 * mm + i * (w - 40 * mm) / 256, h * 0.15, (w - 40 * mm) / 256 + 1, 8 * mm, fill=1, stroke=0)
        c.setFillColorRGB(0, 0, i / 255.0)
        c.rect(20 * mm + i * (w - 40 * mm) / 256, h * 0.1, (w - 40 * mm) / 256 + 1, 8 * mm, fill=1, stroke=0)
    c.setFont("Helvetica-Bold", 24)
    c.setFillColor(colors.black)
    c.drawCentredString(w / 2, h * 0.8, "COLOR BARS / RAMPS")
    c.showPage()
    c.save()


def multipage(path, n=3):
    c = canvas.Canvas(path, pagesize=letter)
    w, h = letter
    for p in range(1, n + 1):
        c.setFont("Helvetica-Bold", 48)
        c.drawCentredString(w / 2, h / 2, f"Page {p} / {n}")
        c.setFont("Helvetica", 12)
        c.drawCentredString(w / 2, h / 2 - 40, "multi-page regression document")
        c.rect(30, 30, w - 60, h - 60, fill=0, stroke=1)
        c.showPage()
    c.save()


def main():
    files = []
    for name, fn in [
        ("text_a4.pdf", lambda p: text_page(p)),
        ("color_a4.pdf", lambda p: color_page(p)),
        ("multipage_letter.pdf", lambda p: multipage(p, 3)),
    ]:
        path = os.path.join(HERE, name)
        fn(path)
        files.append(path)
        print("wrote", path, os.path.getsize(path), "bytes")


if __name__ == "__main__":
    main()
