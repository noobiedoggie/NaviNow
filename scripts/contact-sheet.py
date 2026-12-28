"""Prints the screenshots as one small picture in the build log (base64 WebP), to review a build without downloading it."""
import base64, glob, io, sys
from PIL import Image

shots = [Image.open(f).convert("RGB") for f in sorted(glob.glob(sys.argv[1] + "/*.png"))]
w = 300
shots = [s.resize((w, s.height * w // s.width), Image.LANCZOS) for s in shots]
per = (len(shots) + 1) // 2 or 1
h = max((s.height for s in shots), default=1)
sheet = Image.new("RGB", (per * (w + 8), 2 * (h + 8)), "#888")
for i, s in enumerate(shots):
    sheet.paste(s, (i % per * (w + 8), i // per * (h + 8)))
out = io.BytesIO()
sheet.save(out, "WEBP", quality=72)
data = base64.b64encode(out.getvalue()).decode()
print("SHEET-BEGIN")
for i in range(0, len(data), 4000):
    print("SHEET:" + data[i:i + 4000])
print("SHEET-END")
