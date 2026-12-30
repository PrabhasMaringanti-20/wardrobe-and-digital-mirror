"""Downloads Open Images lists and cuts out the crops that train.py and make_eval.py use. Needs about 6 GB and a fast link."""
import collections, concurrent.futures, csv, io, os, random, sys, urllib.request, zipfile

from PIL import Image

from classes import GROUP_OF, PEOPLE

ROOT = sys.argv[1] if len(sys.argv) > 1 else "work"
LISTS = "https://storage.googleapis.com/openimages/"
PHOTOS = "https://open-images-dataset.s3.amazonaws.com/"
PER_GROUP = {"top": 2600, "layer": 2400, "bottom": 2800, "full": 1600, "foot": 1500, "acc": 1800, "other": 2400}
CLEAN_LIMIT = {"Suit": 800, "Jeans": 1000, "Footwear": 700, "Boot": 400, "High heels": 400, "Sandal": 400}


def get(url, path):
    if not os.path.exists(path):
        urllib.request.urlretrieve(url, path + ".part")
        os.replace(path + ".part", path)
    return path


def read_boxes(split, path, names):
    """Clothing boxes big enough to learn from, and the ids of photos with people in them."""
    boxes, people = collections.defaultdict(list), set()
    for r in csv.DictReader(open(path)):
        label = names.get(r["LabelName"])
        if label in PEOPLE:
            people.add(r["ImageID"])
        if label not in GROUP_OF or "1" in (r["IsGroupOf"], r["IsDepiction"], r["IsTruncated"]):
            continue
        box = [float(r[k]) for k in ("XMin", "YMin", "XMax", "YMax")]
        if (box[2] - box[0]) * (box[3] - box[1]) > 0.06:
            boxes[label].append((split, r["ImageID"], *box))
    return boxes, people


def cut(jobs, folder):
    os.makedirs(folder, exist_ok=True)

    def one(item):
        (split, photo), wanted = item
        try:
            image = Image.open(io.BytesIO(urllib.request.urlopen(f"{PHOTOS}{split}/{photo}.jpg", timeout=20).read())).convert("RGB")
        except OSError:
            return "missing"
        w, h = image.size
        for n, (group, label, x0, y0, x1, y1) in enumerate(wanted):
            mx, my = 0.04 * (x1 - x0), 0.04 * (y1 - y0)
            crop = image.crop((int(max(0, x0 - mx) * w), int(max(0, y0 - my) * h), int(min(1, x1 + mx) * w), int(min(1, y1 + my) * h)))
            crop.thumbnail((288, 288))
            crop.save(f"{folder}/{group}_{label.replace(' ', '-')}_{photo}_{n}.jpg", quality=88)
        return "ok"

    print(folder, collections.Counter(concurrent.futures.ThreadPoolExecutor(32).map(one, jobs.items())))


def plan(chosen):
    jobs = collections.defaultdict(list)
    for label, boxes in chosen.items():
        for split, photo, *box in boxes:
            jobs[split, photo].append((GROUP_OF[label], label, *box))
    return jobs


def main():
    random.seed(7)
    os.makedirs(ROOT, exist_ok=True)
    names = dict(csv.reader(open(get(LISTS + "v5/class-descriptions-boxable.csv", f"{ROOT}/classes.csv"))))
    boxes, people = read_boxes("train", get(LISTS + "v6/oidv6-train-annotations-bbox.csv", f"{ROOT}/train.csv"), names)

    mixed = {}
    for group, need in PER_GROUP.items():
        labels = sorted((l for l in boxes if GROUP_OF[l] == group), key=lambda l: len(boxes[l]))
        for i, label in enumerate(labels):
            take = min(len(boxes[label]), need // (len(labels) - i))
            need -= take
            mixed[label] = random.sample(boxes[label], take)
    cut(plan(mixed), f"{ROOT}/mixed")

    # Clothes shown without a person look most like wardrobe photos, so take more of them.
    clean = {}
    for label, all_boxes in boxes.items():
        free = [b for b in all_boxes if b[1] not in people]
        limit = CLEAN_LIMIT.get(label, {"other": 120, "acc": 260}.get(GROUP_OF[label], 1200))
        clean[label] = random.sample(free, min(len(free), limit))
    cut(plan(clean), f"{ROOT}/clean")

    # Checking uses the validation and test photos, which training never sees.
    checks, outlines = collections.defaultdict(list), []
    for split in ("validation", "test"):
        found, crowd = read_boxes(split, get(f"{LISTS}v5/{split}-annotations-bbox.csv", f"{ROOT}/{split}.csv"), names)
        for label, all_boxes in found.items():
            checks[label] += [b for b in all_boxes if b[1] not in crowd]
        for r in csv.DictReader(open(get(f"{LISTS}v5/{split}-annotations-object-segmentation.csv", f"{ROOT}/{split}-outlines.csv"))):
            area = (float(r["BoxXMax"]) - float(r["BoxXMin"])) * (float(r["BoxYMax"]) - float(r["BoxYMin"]))
            if GROUP_OF.get(names.get(r["LabelName"]), "other") != "other" and r["ImageID"] not in crowd and area > 0.08:
                outlines.append((split, r["ImageID"], names[r["LabelName"]], r["MaskPath"]))
    grouped = collections.defaultdict(list)
    for label, all_boxes in checks.items():
        grouped[GROUP_OF[label]] += [(label, b) for b in all_boxes]
    held = collections.defaultdict(list)
    for group, items in grouped.items():
        for label, box in random.sample(items, min(len(items), 220)):
            held[label].append(box)
    cut(plan(held), f"{ROOT}/check")

    os.makedirs(f"{ROOT}/outlined", exist_ok=True)
    for split, photo, label, mask in outlines:
        pack = get(f"{LISTS}v5/{split}-masks/{split}-masks-{mask[0]}.zip", f"{ROOT}/{split}-{mask[0]}.zip")
        stem = f"{ROOT}/outlined/{label.replace(' ', '-')}_{photo}_{mask[:-4].split('_')[-1]}"
        with zipfile.ZipFile(pack) as z:
            open(stem + ".png", "wb").write(z.read(mask))
        get(f"{PHOTOS}{split}/{photo}.jpg", stem + ".jpg")


if __name__ == "__main__":
    main()
