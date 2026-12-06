"""Make the Mac app icon (desktop/build/icon/icon.png, 1024 px) from the phone's goat icon: the middle of
the adaptive icon set in a rounded square with a soft shadow, at the size macOS icons use (824 of 1024 px).
.github/workflows/mac.yml turns it into icon.icns.
    python3 desktop/make_icon.py"""
import os
from PIL import Image, ImageDraw, ImageFilter

here = os.path.dirname(os.path.abspath(__file__))
src = os.path.join(here, "..", "app", "src", "main", "res", "mipmap-xxxhdpi", "ic_launcher_goat_fg.png")
out = os.path.join(here, "build", "icon", "icon.png")
S, B, R = 1024, 824, 185                       # canvas, rounded square, corner radius
o = (S - B) // 2

fg = Image.open(src).convert("RGBA")
n = fg.size[0]
m = round(n * 15 / 108)                        # the adaptive icon's outer margin, mostly cropped away
art = fg.crop((m, m, n - m, n - m)).resize((B, B), Image.LANCZOS)
mask = Image.new("L", (B, B), 0)
ImageDraw.Draw(mask).rounded_rectangle((0, 0, B - 1, B - 1), R, fill=255)

icon = Image.new("RGBA", (S, S), (0, 0, 0, 0))
shadow = Image.new("RGBA", (S, S), (0, 0, 0, 0))
ImageDraw.Draw(shadow).rounded_rectangle((o, o + 12, o + B - 1, o + B + 11), R, fill=(0, 0, 0, 90))
icon = Image.alpha_composite(icon, shadow.filter(ImageFilter.GaussianBlur(14)))
icon.paste(art, (o, o), mask)

os.makedirs(os.path.dirname(out), exist_ok=True)
icon.save(out)
print("wrote", out)
