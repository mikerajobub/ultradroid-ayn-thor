"""Take the game-owned pieces the mod needs from YOUR copy of the port. Nothing here is shipped with the kit.

usage: prepare.py <your ultrakill apk>      needs: pip install UnityPy Pillow av
"""
import io
import os
import sys
import tempfile
import zipfile

import av
import UnityPy
from PIL import Image, ImageFont

RATE, FRAMES = 15, 240
kit = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
splash = os.path.join(kit, "device", "splash")
assets = os.path.join(kit, "app", "src", "main", "assets")
os.makedirs(splash, exist_ok=True)
os.makedirs(assets, exist_ok=True)

with tempfile.TemporaryDirectory() as temp:
    with zipfile.ZipFile(sys.argv[1]) as apk:
        for name in apk.namelist():
            if name.startswith("assets/bin/Data/") and "/Managed/" not in name:
                apk.extract(name, temp)
    data = os.path.join(temp, "assets", "bin", "Data")
    env = UnityPy.load(os.path.join(data, "data.unity3d"))
    clip, images, font = None, {}, None
    for obj in env.objects:
        kind = obj.type.name
        if kind == "VideoClip" and obj.peek_name() == "splashscreen":
            clip = obj.read().m_ExternalResources
        elif kind == "Sprite" and obj.peek_name() in ("violence1", "violence2"):
            images[obj.peek_name()] = obj.read().image
        elif kind == "Font" and font is None:
            raw = obj.read().m_FontData
            if raw:
                data_ = bytes((b & 0xFF) for b in raw)
                try:
                    if ImageFont.truetype(io.BytesIO(data_), 20).getname()[0] == "VCR OSD Mono":
                        font = data_
                except OSError:
                    pass
    if font is None or clip is None:
        sys.exit("Could not find the font or boot video: is this the v8c2 port?")
    with open(os.path.join(assets, "vcr_osd_mono.ttf"), "wb") as f:
        f.write(font)
    for name, image in images.items():
        image.resize((960, 540), Image.LANCZOS).save(os.path.join(splash, name + ".png"))
    with open(os.path.join(data, os.path.basename(clip.m_Source)), "rb") as f:
        f.seek(clip.m_Offset)
        video = f.read(clip.m_Size)
    index, last = 0, None
    with av.open(io.BytesIO(video)) as container:
        for frame in container.decode(video=0):
            while index < FRAMES and frame.time is not None and frame.time >= index / RATE:
                last = frame.to_image().resize((620, 349), Image.LANCZOS)
                last.save(os.path.join(splash, f"f{index:03d}.jpg"), quality=85)
                index += 1
    while index < FRAMES and last is not None:
        last.save(os.path.join(splash, f"f{index:03d}.jpg"), quality=85)
        index += 1
    env = None
print(f"font, {index} boot frames, {len(images)} warning images extracted from your copy")