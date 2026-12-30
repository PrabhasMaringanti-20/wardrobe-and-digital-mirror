"""Builds the folder that VisionTest scores: single crops, and group photos pasted together from hand-outlined items."""
import collections, glob, os, random, shutil, sys

import numpy as np
from PIL import Image, ImageFilter
from scipy import ndimage

from classes import group, photo

ROOT = sys.argv[1] if len(sys.argv) > 1 else "work"
OUT = sys.argv[2] if len(sys.argv) > 2 else f"{ROOT}/eval"
SIDE = 900


def backdrop(n):
    """Every third backdrop is one colour. The rest have a cloth-like or wood-like pattern."""
    colour = np.array([random.randint(150, 240) if n % 3 == 0 else random.randint(90, 220) for _ in range(3)], float)
    if n % 3 == 0:
        return Image.new("RGB", (SIDE, SIDE), tuple(int(c) for c in colour))
    rng = np.random.default_rng(n)
    broad = ndimage.gaussian_filter(rng.normal(size=(SIDE, SIDE)), (30, 8 if n % 3 == 1 else 40))
    fine = ndimage.gaussian_filter1d(rng.normal(size=(SIDE, SIDE)), 20, axis=1)
    return Image.fromarray((colour + (broad / broad.std())[..., None] * 14 + (fine / fine.std())[..., None] * 6).clip(0, 255).astype("uint8"))


def group_photo(items, n, fill):
    count = random.randint(2, 6)
    image, shapes = backdrop(n), []
    columns = 3 if count > 4 else 2
    rows = -(-count // columns)
    cell = SIDE // columns, SIDE // rows
    for i in range(count):
        path = random.choice(items[random.choice(sorted(items))])
        source = Image.open(path[:-4] + ".jpg").convert("RGB")
        outline = Image.open(path).convert("L").resize(source.size)
        box = outline.getbbox()
        source, outline = source.crop(box), outline.crop(box)
        scale = min(cell[0] * fill / source.width, cell[1] * fill / source.height)
        size = max(1, int(source.width * scale)), max(1, int(source.height * scale))
        source, outline = source.resize(size), outline.resize(size).filter(ImageFilter.GaussianBlur(1))
        at = i % columns * cell[0] + (cell[0] - size[0]) // 2, i // columns * cell[1] + (cell[1] - size[1]) // 2
        shadow = Image.new("L", image.size, 0)
        shadow.paste(outline, (at[0] + 4, at[1] + 6))
        dark = Image.fromarray((np.asarray(image) * 0.6).astype("uint8"))
        image = Image.composite(dark, image, shadow.filter(ImageFilter.GaussianBlur(6)).point(lambda v: v * 0.6))
        image.paste(source, at, outline)
        shape = Image.new("L", image.size, 0)
        shape.paste(outline, at)
        shape = np.asarray(shape) > 127
        shapes = [s & ~shape for s in shapes] + [shape]  # Count only what is still visible.
    return image, shapes


def main():
    for folder in ("items", "outlined", "apart", "overlapping"):
        os.makedirs(f"{OUT}/{folder}", exist_ok=True)
    random.seed(5)
    held = [f for f in sorted(glob.glob(f"{ROOT}/clean/*.jpg")) if photo(f)[0] in "012"]
    random.shuffle(held)
    seen = collections.Counter()
    for f in sorted(glob.glob(f"{ROOT}/check/*.jpg")) + held:
        seen[group(f)] += 1
        if seen[group(f)] <= 180:
            shutil.copy(f, f"{OUT}/items/{group(f)}_{seen[group(f)]:03d}.jpg")
    items = collections.defaultdict(list)
    for path in sorted(glob.glob(f"{ROOT}/outlined/*.png")):
        items[group(path)].append(path)
    paths = [p for group_paths in items.values() for p in group_paths]
    for n, path in enumerate(random.sample(paths, min(len(paths), 200))):
        source = Image.open(path[:-4] + ".jpg").convert("RGB")
        source.save(f"{OUT}/outlined/{n:03d}.jpg", quality=92)
        Image.open(path).convert("L").resize(source.size).save(f"{OUT}/outlined/{n:03d}.png")
    for folder, fill, count in (("apart", 0.92, 60), ("overlapping", 1.22, 30)):
        random.seed(99)
        for n in range(count):
            image, shapes = group_photo(items, n + 500, fill)
            image.save(f"{OUT}/{folder}/{n:03d}.jpg", quality=92)
            with open(f"{OUT}/{folder}/{n:03d}.txt", "w") as boxes:
                for shape in shapes:
                    ys, xs = np.where(shape)
                    if len(ys) > 400:
                        print(*(round(v / SIDE, 4) for v in (xs.min(), ys.min(), xs.max() + 1, ys.max() + 1)), file=boxes)


if __name__ == "__main__":
    main()
