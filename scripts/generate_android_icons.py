import os
from PIL import Image, ImageDraw, ImageFilter

project_root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
src_img_path = os.path.join(project_root, "art", "w3ir_notepad_icon_master.jpg")
if not os.path.exists(src_img_path):
    raise SystemExit(f"Master icon not found: {src_img_path}")

res_dir = os.path.join(project_root, "app", "src", "main", "res")
play_icon_path = os.path.join(project_root, "docs", "play-store", "icon-512.png")

# Adaptive-icon foreground size (108dp) per density.
# minSdk is 26, so launchers always use the adaptive icon (mipmap-anydpi-v26/ic_launcher.xml):
# legacy square/round ic_launcher bitmaps would never be shown and are not generated.
densities = {
    "mipmap-mdpi": 108,
    "mipmap-hdpi": 162,
    "mipmap-xhdpi": 216,
    "mipmap-xxhdpi": 324,
    "mipmap-xxxhdpi": 432,
}

# The artwork is fully opaque, so lossy WebP at q90 is visually identical to PNG
# (mean difference ~1/255 per channel) at ~1/10 of the size. WebP: Android 4.3+.
WEBP_QUALITY = 90

src = Image.open(src_img_path).convert("RGBA")
w, h = src.size
assert w == h, f"Expected square master image, got {w}x{h}"

# Sample the 4 corners of the source background and build a clean bilinear gradient
# (avoids any dark halo from blurring the foreground notebook).
m = max(8, w // 32)
c_tl = src.getpixel((m, m))
c_tr = src.getpixel((w - 1 - m, m))
c_bl = src.getpixel((m, h - 1 - m))
c_br = src.getpixel((w - 1 - m, h - 1 - m))

grad_2x2 = Image.new("RGBA", (2, 2))
grad_2x2.putpixel((0, 0), c_tl)
grad_2x2.putpixel((1, 0), c_tr)
grad_2x2.putpixel((0, 1), c_bl)
grad_2x2.putpixel((1, 1), c_br)
bg_pad = grad_2x2.resize((w, h), Image.Resampling.BILINEAR)

# The master artwork already has ~16% margin around the notebook, so scaling to 90%
# keeps it large and crisp on phones while leaving clean breathing room on circular masks.
scale_factor = 0.90
inner_sz = int(round(w * scale_factor))
offset = (w - inner_sz) // 2

inner = src.resize((inner_sz, inner_sz), Image.Resampling.LANCZOS)
feather = max(24, int(round(inner_sz * 0.06)))
alpha_mask = Image.new("L", (inner_sz, inner_sz), 255)
ImageDraw.Draw(alpha_mask).rectangle((0, 0, inner_sz - 1, inner_sz - 1), outline=0, width=feather)
alpha_mask = alpha_mask.filter(ImageFilter.GaussianBlur(radius=feather // 2))

fg_master = bg_pad.copy()
fg_master.paste(inner, (offset, offset), mask=alpha_mask)

# For the Play Store 512px icon, crop 6% off each edge so the notebook fills it cleanly.
crop_margin = int(round(w * 0.06))
tight_src = src.crop((crop_margin, crop_margin, w - crop_margin, h - crop_margin))

total = 0
for folder, fg_size in densities.items():
    target_folder = os.path.join(res_dir, folder)
    os.makedirs(target_folder, exist_ok=True)

    # Remove outputs of older versions of this script: a stale ic_launcher_foreground.png next
    # to the .webp would be a duplicate resource, and the legacy bitmaps are unused.
    for stale in ("ic_launcher.png", "ic_launcher_round.png", "ic_launcher_foreground.png"):
        stale_path = os.path.join(target_folder, stale)
        if os.path.exists(stale_path):
            os.remove(stale_path)

    # Adaptive icon foreground (108dp), full-bleed artwork
    fg_img = fg_master.resize((fg_size, fg_size), Image.Resampling.LANCZOS).convert("RGB")
    out_path = os.path.join(target_folder, "ic_launcher_foreground.webp")
    fg_img.save(out_path, "WEBP", quality=WEBP_QUALITY, method=6)
    total += os.path.getsize(out_path)

# Play Store 512x512 icon: Google Play requires PNG
os.makedirs(os.path.dirname(play_icon_path), exist_ok=True)
tight_src.resize((512, 512), Image.Resampling.LANCZOS).save(play_icon_path, "PNG", optimize=True)

print(f"Generated adaptive-icon foregrounds ({total // 1024} KB in total) and docs/play-store/icon-512.png.")
