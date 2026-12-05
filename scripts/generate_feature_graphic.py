"""Google Play feature graphic (1024x500): icon, name in the app's pixel font, three theme
screenshots. Run after the screenshots: python scripts/generate_feature_graphic.py"""
import pathlib
from PIL import Image, ImageDraw, ImageFont

ROOT = pathlib.Path(__file__).resolve().parent.parent
PS = ROOT / "docs" / "play-store"
SHOTS = PS / "screenshots" / "en-US"
W, H = 1024, 500
BLUE = (18, 64, 143)

img = Image.new("RGB", (W, H), BLUE)
d = ImageDraw.Draw(img)
font = str(ROOT / "app" / "src" / "main" / "res" / "font" / "w3ir_pixel.ttf")

icon = Image.open(PS / "icon-512.png").convert("RGBA").resize((150, 150), Image.LANCZOS)
mask = Image.new("L", icon.size, 0)
ImageDraw.Draw(mask).rounded_rectangle((0, 0, 149, 149), 34, fill=255)
img.paste(icon, (56, 92), mask)
d.text((56, 270), "W3ir Notepad", font=ImageFont.truetype(font, 58), fill="white")
small = ImageFont.truetype(font, 26)
d.text((58, 350), "Plain text. Offline.", font=small, fill=(205, 220, 245))
d.text((58, 388), "No ads, no tracking.", font=small, fill=(205, 220, 245))

# three phones, cropped to the top of the list, slightly overlapping
x = 560
for name in ["01-list-classic", "03-list-lcd", "05-list-amoled"]:
    shot = Image.open(SHOTS / f"{name}.png").convert("RGB").crop((0, 0, 1080, 1500))
    shot = shot.resize((150, 208 * 2), Image.LANCZOS)
    frame = Image.new("RGB", (shot.width + 12, shot.height + 12), (10, 20, 40))
    frame.paste(shot, (6, 6))
    img.paste(frame, (x, 50))
    x += 150
img.save(PS / "feature-graphic-1024x500.png")
print("ok", img.size)
