"""Train the banknote classifier the app uses (app/src/main/assets/currency.tflite).

Setup:   pip install tensorflow pillow, and mediapipe (only for the metadata step)
Data:    python tools/fetch_currency.py  -> folders 10, 20, 50, 100, 200, 500, 2000 (CC BY 4.0, doi 10.17632/48ympv8jjf.1)
         plus any folder of photos without notes for the class "none".
Run:     python tools/train_currency.py currency_data path/to/other_photos out_dir

Files are named <source>__<n>.jpg. All copies of one source photo stay on the same side of the train/test split;
splitting at random would test on near-copies of the training photos and report a falsely high accuracy.
The 20 rupee photos are the old red note only: the new green 20 is not in this dataset.
"""
import pathlib, random, sys, zlib
import numpy as np, tensorflow as tf

SIZE, LABELS = 224, ["10", "20", "50", "100", "200", "500", "2000", "none"]
notes, other, out = map(pathlib.Path, sys.argv[1:4])
out.mkdir(parents=True, exist_ok=True)
random.seed(1); tf.random.set_seed(1); np.random.seed(1)

files = [(p, i, p.stem.split("__")[0]) for i, l in enumerate(LABELS[:-1]) for p in (notes / l).glob("*.jpg")]
neg = sorted(p for p in other.rglob("*") if p.suffix.lower() in (".jpg", ".jpeg"))
random.shuffle(neg)
files += [(p, 7, p.stem) for p in neg[:900]]
fold = lambda f: zlib.crc32(f"{f[1]}/{f[2]}".encode()) % 100
parts = {"train": [f for f in files if fold(f) < 70], "val": [f for f in files if 70 <= fold(f) < 85], "test": [f for f in files if fold(f) >= 85]}
print({k: len(v) for k, v in parts.items()}, flush=True)


def load(path, y):
    im = tf.io.decode_jpeg(tf.io.read_file(path), channels=3)
    return tf.cast(tf.image.resize(im, (SIZE, SIZE)), tf.float32), y  # stretched, as MediaPipe does on the phone


def augment(x, y):  # a blind user holds the note at any angle, near or far, in poor light
    x = tf.image.rot90(x, tf.random.uniform([], 0, 4, tf.int32))
    b = tf.random.uniform([], 0.55, 1.0); a = tf.random.uniform([], 0.75, 1.0)
    h, w = tf.cast(SIZE * b, tf.int32), tf.cast(SIZE * b * a, tf.int32)
    if tf.random.uniform([]) < 0.35:  # far away: shrink onto a plain background
        small = tf.image.resize(x, (h, w))
        x = tf.image.resize_with_crop_or_pad(small - 128.0, SIZE, SIZE) + 128.0
    else:
        x = tf.image.resize(tf.image.random_crop(x, (h, w, 3)), (SIZE, SIZE))
    x = tf.image.random_brightness(x, 45); x = tf.image.random_contrast(x, 0.6, 1.4); x = tf.image.random_saturation(x, 0.6, 1.3)
    return tf.clip_by_value(x, 0, 255), y


def ds(part, train=False):
    fs = parts[part][:]
    if train: random.shuffle(fs)
    d = tf.data.Dataset.from_tensor_slices(([str(f[0]) for f in fs], [f[1] for f in fs])).map(load, tf.data.AUTOTUNE).cache()
    if train: d = d.shuffle(1000).map(augment, tf.data.AUTOTUNE)
    return d.map(lambda x, y: (x / 127.5 - 1, y)).batch(32).prefetch(4)


base = tf.keras.applications.MobileNetV2((SIZE, SIZE, 3), alpha=1.0, include_top=False, pooling="avg")
base.trainable = False
model = tf.keras.Sequential([base, tf.keras.layers.Dropout(0.3), tf.keras.layers.Dense(len(LABELS), activation="softmax")])
train, val, test = ds("train", True), ds("val"), ds("test")
best = str(out / "best.keras")


def fit(lr, epochs):
    model.compile(tf.keras.optimizers.Adam(lr), "sparse_categorical_crossentropy", metrics=["accuracy"])
    model.fit(train, validation_data=val, epochs=epochs, verbose=2, callbacks=[
        tf.keras.callbacks.ModelCheckpoint(best, monitor="val_loss", save_best_only=True)])


fit(2e-3, 4)
base.trainable = True
for l in base.layers[:80]: l.trainable = False
for l in base.layers:
    if isinstance(l, tf.keras.layers.BatchNormalization): l.trainable = False
fit(1e-4, 8)
model = tf.keras.models.load_model(best)

raw = tf.lite.TFLiteConverter.from_keras_model(model)
raw.optimizations = [tf.lite.Optimize.DEFAULT]
raw.target_spec.supported_types = [tf.float16]
(out / "raw.tflite").write_bytes(raw.convert())

# Judge the exported file itself, at the confidence the app requires (0.80).
it = tf.lite.Interpreter(str(out / "raw.tflite")); it.allocate_tensors()
i, o = it.get_input_details()[0]["index"], it.get_output_details()[0]["index"]
for name, turn in (("upright", 0), ("turned 90", 1)):
    conf = np.zeros((8, 8), int); said = right = 0
    for x, y in test.unbatch().as_numpy_iterator():
        it.set_tensor(i, np.rot90(x, turn)[None].astype("float32")); it.invoke(); p = it.get_tensor(o)[0]
        k = int(p.argmax()); conf[y, k] += 1
        if p[k] >= 0.8: said += 1; right += k == y
    print(f"TEST {name}: accuracy {conf.trace() / conf.sum():.3f}; at 0.80 it answers {said / conf.sum():.1%} and is right {right / said:.1%} of those")
    print("rows=true, columns=predicted", LABELS); print(conf, flush=True)

try:
    from mediapipe.tasks.cc.metadata.python import _pywrap_metadata_version  # noqa: F401
except ImportError:  # missing from the Windows build; it only reports the oldest parser that can read the metadata
    import types
    for m in ("mediapipe.tasks.cc", "mediapipe.tasks.cc.metadata", "mediapipe.tasks.cc.metadata.python"):
        sys.modules.setdefault(m, types.ModuleType(m))
    v = types.ModuleType("v"); v.GetMinimumMetadataParserVersion = lambda _: "1.0.0"
    sys.modules["mediapipe.tasks.cc.metadata.python"]._pywrap_metadata_version = v
from mediapipe.tasks.python.metadata.metadata_writers import image_classifier, metadata_writer
w = image_classifier.MetadataWriter.create(bytearray((out / "raw.tflite").read_bytes()), [127.5], [127.5], metadata_writer.Labels().add(LABELS))
(out / "currency.tflite").write_bytes(w.populate()[0])
print("wrote", out / "currency.tflite")
