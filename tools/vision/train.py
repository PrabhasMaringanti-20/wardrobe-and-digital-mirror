"""Teaches MobileNetV3-Small to name a clothing crop. About 40 minutes on four processor cores."""
import collections, glob, random, sys

import numpy as np
import tensorflow as tf

from classes import CLASSES, group, photo

K = tf.keras
ROOT = sys.argv[1] if len(sys.argv) > 1 else "work"
EPOCHS = int(sys.argv[2]) if len(sys.argv) > 2 else 7
# How often each clean crop is repeated, and how much of the mixed set is kept, to even out the groups.
REPEAT = {"top": 5, "bottom": 2, "full": 3, "layer": 2, "foot": 1, "acc": 1, "other": 1}
KEEP = {"top": 1, "bottom": 0.4, "full": 0.5, "layer": 0.4, "foot": 0.3, "acc": 0.4, "other": 0.4}


def dataset(files, training):
    def load(path, label):
        x = tf.image.decode_jpeg(tf.io.read_file(path), 3)
        if training:
            x = tf.cast(tf.image.random_crop(tf.image.resize(x, (244, 244)), (224, 224, 3)), tf.float32)
            x = tf.image.random_contrast(tf.image.random_brightness(tf.image.random_flip_left_right(x), 30), 0.75, 1.3)
            x = tf.image.random_hue(tf.clip_by_value(tf.image.random_saturation(x / 255, 0.6, 1.4), 0, 1), 0.1) * 255
        else:
            x = tf.cast(tf.image.resize(x, (224, 224)), tf.float32)
        return tf.clip_by_value(x, 0, 255), label

    data = tf.data.Dataset.from_tensor_slices((files, [CLASSES.index(group(f)) for f in files]))
    return (data.shuffle(len(files)) if training else data).map(load, 4).batch(64).prefetch(3)


def main():
    random.seed(5)
    clean = sorted(glob.glob(f"{ROOT}/clean/*.jpg"))
    held = [f for f in clean if photo(f)[0] in "012"]  # Whole photos are held back, so no photo is on both sides.
    held_photos = {photo(f) for f in held}
    files = [f for f in glob.glob(f"{ROOT}/mixed/*.jpg") if photo(f) not in held_photos and random.random() < KEEP[group(f)]]
    files += [f for f in clean if photo(f) not in held_photos for _ in range(REPEAT[group(f)])]
    random.shuffle(files)
    random.shuffle(held)
    seen = collections.Counter()
    check = glob.glob(f"{ROOT}/check/*.jpg")
    for f in held:
        seen[group(f)] += 1
        if seen[group(f)] <= 150:
            check.append(f)
    truth = np.array([CLASSES.index(group(f)) for f in check])
    counts = collections.Counter(map(group, files))
    weights = {i: len(files) / len(CLASSES) / counts[c] for i, c in enumerate(CLASSES)}

    base = K.applications.MobileNetV3Small(input_shape=(224, 224, 3), include_top=False, weights="imagenet", pooling="avg")
    model = K.Model(base.input, K.layers.Dense(len(CLASSES), activation="softmax")(K.layers.Dropout(0.3)(base.output)))

    def report(name):
        answer = model.predict(dataset(check, False), verbose=0).argmax(1)
        table = np.zeros((len(CLASSES),) * 2, int)
        np.add.at(table, (truth, answer), 1)
        print(name, "correct", round((answer == truth).mean(), 3), "average per class", round((np.diag(table) / table.sum(1)).mean(), 3))
        print(table, flush=True)

    data = dataset(files, True)
    base.trainable = False
    model.compile(K.optimizers.Adam(1e-3), "sparse_categorical_crossentropy")
    model.fit(data, epochs=1, class_weight=weights, verbose=0)
    report("last layer only")
    base.trainable = True
    for layer in base.layers:
        layer.trainable = not isinstance(layer, K.layers.BatchNormalization)
    model.compile(K.optimizers.Adam(K.optimizers.schedules.CosineDecay(3e-4, EPOCHS * len(files) // 64)), "sparse_categorical_crossentropy")
    for epoch in range(EPOCHS):
        model.fit(data, epochs=1, class_weight=weights, verbose=0)
        report(f"round {epoch + 1}")
        model.save(f"{ROOT}/clothing.keras")


if __name__ == "__main__":
    main()
