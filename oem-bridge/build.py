"""Build a Zeekr-adapted APK on top of the official FN Music APK.

Only the Android shell is patched: App.onCreate, AudioService.onCreate, the
Zeekr media-config metadata and an added classes3.dex. Flutter assets, libapp.so,
native libraries and the official FnID login UI remain byte-for-byte untouched.

Usage:
  python oem-bridge/build.py --apk /path/to/official.apk --out /path/to/output.apk
"""

import argparse
import glob
import hashlib
import os
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
REPO = ROOT.parent


def run(cmd, env=None):
    print("+", " ".join(str(c) for c in cmd[:4]), flush=True)
    subprocess.run([str(c) for c in cmd], check=True, env=env)


def find_sdk():
    for key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if os.environ.get(key):
            return Path(os.environ[key])
    for p in (Path("D:/AndroidSdk"), Path.home() / "AppData/Local/Android/Sdk"):
        if p.is_dir():
            return p
    raise SystemExit("Set ANDROID_HOME to your Android SDK directory")


def find_aar(artifact: str, version: str, env_var: str):
    env = os.environ.get(env_var)
    if env:
        return Path(env)
    roots = [
        Path(os.environ.get("GRADLE_USER_HOME", "")),
        Path.home() / ".gradle",
        Path("D:/CodexBridge/.gradle-mobile-ci"),
    ]
    for root in roots:
        if not root:
            continue
        pattern = str(root / f"**/{artifact}/{version}/*/{artifact}-{version}.aar")
        for hit in glob.glob(pattern, recursive=True):
            return Path(hit)
    raise SystemExit(f"Set {env_var} to {artifact} {version} aar")


def patch(path: Path, old: str, new: str):
    text = path.read_text(encoding="utf-8")
    if new in text:
        return
    if old not in text:
        raise SystemExit("Patch anchor not found in " + str(path))
    path.write_text(text.replace(old, new, 1), encoding="utf-8")


def insert_dex(apk: Path, dex: Path):
    tmp = apk.with_suffix(".withdex.apk")
    with zipfile.ZipFile(apk) as src, zipfile.ZipFile(tmp, "w") as dst:
        for info in src.infolist():
            data = src.read(info.filename)
            zi = zipfile.ZipInfo(info.filename, date_time=info.date_time)
            zi.compress_type = info.compress_type
            zi.external_attr = info.external_attr
            dst.writestr(zi, data)
        dst.writestr("classes3.dex", dex.read_bytes(), compress_type=zipfile.ZIP_DEFLATED)
    tmp.replace(apk)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--apk", required=True, help="Official FN Music APK")
    ap.add_argument("--out", required=True, help="Output signed APK")
    ap.add_argument("--apktool", default=os.environ.get("APKTOOL_JAR"))
    ap.add_argument("--work", default=str(Path("D:/tmp/oemtools/build")))
    args = ap.parse_args()

    official = Path(args.apk).resolve()
    out = Path(args.out).resolve()
    work = Path(args.work).resolve()
    sdk = find_sdk()
    bt = sdk / "build-tools/35.0.0"
    apktool = Path(args.apktool) if args.apktool else Path("D:/tmp/oemtools/apktool.jar")
    media_aar = find_aar("media", "1.7.0", "MEDIA_AAR")
    core_aar = find_aar("core", "1.13.1", "CORE_AAR")
    props = REPO / "android/local.properties"

    if not apktool.is_file():
        raise SystemExit("Set APKTOOL_JAR to apktool.jar")
    work.mkdir(parents=True, exist_ok=True)
    for sub in ("classes", "dexout"):
        target = work / sub
        if target.is_dir():
            for item in target.rglob("*"):
                if item.is_file():
                    item.unlink()

    # 1. Compile the self-contained bridge dex (support-v4 compat classes are supplied by the host APK).
    classes = work / "classes"
    dexout = work / "dexout"
    classes.mkdir()
    dexout.mkdir()
    jars = []
    for name, aar in (("media", media_aar), ("core", core_aar)):
        folder = work / name
        folder.mkdir(exist_ok=True)
        with zipfile.ZipFile(aar) as z:
            z.extract("classes.jar", folder)
        jars.append(folder / "classes.jar")
    sources = sorted(str(p) for p in (ROOT / "src").rglob("*.java"))
    classpath = os.pathsep.join([str(sdk / "platforms/android-35/android.jar")] + [str(j) for j in jars])
    run(["javac", "--release", "8", "-encoding", "UTF-8", "-cp", classpath, "-d", classes] + sources)
    run([bt / "d8.bat", "--min-api", "24", "--output", dexout]
        + sorted(str(p) for p in classes.rglob("*.class")))
    bridge_dex = dexout / "classes.dex"

    # 2. Decode only the official Android shell.
    decoded = work / "app"
    run(["java", "-jar", apktool, "d", "-f", "-o", decoded, official])

    app_smali = decoded / "smali_classes2/com/trim/music/App.smali"
    patch(
        app_smali,
        "    .line 21\n    .line 22\n    .line 23\n    return-void\n.end method",
        "    .line 21\n    .line 22\n    .line 23\n"
        "    invoke-static {p0}, Lcom/cvencent/fnmusic/zeekr/oem/OemBridge;->attach(Landroid/content/Context;)V\n"
        "\n    return-void\n.end method",
    )

    audio_smali = decoded / "smali/com/ryanheise/audioservice/AudioService.smali"
    patch(
        audio_smali,
        "    .line 30\n"
        "    .line 31\n"
        "    .line 32\n"
        "    iput-object v0, p0, Lcom/ryanheise/audioservice/AudioService;->y:Landroid/support/v4/media/session/MediaSessionCompat;",
        "    .line 30\n"
        "    .line 31\n"
        "    .line 32\n"
        "    iput-object v0, p0, Lcom/ryanheise/audioservice/AudioService;->y:Landroid/support/v4/media/session/MediaSessionCompat;\n"
        "\n"
        "    invoke-static {p0}, Lcom/cvencent/fnmusic/zeekr/oem/OemBridge;->onAudioService(Ljava/lang/Object;)V",
    )

    manifest = decoded / "AndroidManifest.xml"
    text = manifest.read_text(encoding="utf-8")
    meta = '<meta-data android:name="ZeekrMediaClientSupport" android:resource="@xml/zeekr_media_config" />'
    if meta not in text:
        idx = text.index("<application ")
        end = text.index(">", idx) + 1
        text = text[:end] + "\n    " + meta + text[end:]
        manifest.write_text(text, encoding="utf-8")

    provider = (
        '<provider android:name="androidx.core.content.FileProvider" '
        'android:authorities="com.trim.music.oem.artwork" '
        'android:exported="false" android:grantUriPermissions="true">'
        '<meta-data android:name="android.support.FILE_PROVIDER_PATHS" '
        'android:resource="@xml/oem_artwork_paths" />'
        '</provider>'
    )
    if provider not in text:
        idx = text.rindex("</application>")
        text = text[:idx] + "    " + provider + "\n" + text[idx:]
        manifest.write_text(text, encoding="utf-8")

    xml_dir = decoded / "res/xml"
    xml_dir.mkdir(parents=True, exist_ok=True)
    for name in ("zeekr_media_config.xml", "oem_artwork_paths.xml"):
        shutil.copyfile(ROOT / "res/xml" / name, xml_dir / name)

    # 3. Rebuild, append our dex, align and sign with the project release key.
    unsigned = work / "unsigned.apk"
    run(["java", "-jar", apktool, "b", "-f", "-o", unsigned, decoded])
    insert_dex(unsigned, bridge_dex)
    aligned = work / "aligned.apk"
    run([bt / "zipalign.exe", "-f", "-p", "4", unsigned, aligned])

    kv = {}
    for line in props.read_text(encoding="utf-8").splitlines():
        if "=" in line and not line.strip().startswith("#"):
            k, v = line.split("=", 1)
            kv[k.strip()] = v.strip().replace("\\", "/")
    ks = Path(kv["release.storeFile"])
    if not ks.is_absolute():
        ks = (REPO / "android" / ks).resolve()
    env = os.environ.copy()
    env["FN_KS_PASS"] = kv["release.storePassword"]
    env["FN_KEY_PASS"] = kv["release.keyPassword"]
    run([
        "java", "-jar", bt / "lib/apksigner.jar", "sign",
        "--ks", ks,
        "--ks-pass", "env:FN_KS_PASS",
        "--key-pass", "env:FN_KEY_PASS",
        "--ks-key-alias", kv["release.keyAlias"],
        "--v1-signing-enabled", "false",
        "--v2-signing-enabled", "true",
        "--out", out,
        aligned,
    ], env=env)
    run(["java", "-jar", bt / "lib/apksigner.jar", "verify", "--verbose", out])
    digest = hashlib.sha256(out.read_bytes()).hexdigest()
    print("OUTPUT", out, out.stat().st_size, digest, flush=True)


if __name__ == "__main__":
    main()
