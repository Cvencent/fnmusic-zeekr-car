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
    candidates = [Path(os.environ[k]) for k in ("ANDROID_HOME", "ANDROID_SDK_ROOT") if os.environ.get(k)]
    candidates.extend([Path("D:/AndroidSdk"), Path.home() / "AppData/Local/Android/Sdk"])
    for p in candidates:
        if (p / 'platforms/android-35/android.jar').is_file() and (p / 'build-tools/35.0.0/d8.bat').is_file():
            return p
    raise SystemExit("Set ANDROID_HOME to an Android SDK with platform 35 and build-tools 35.0.0")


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
    ap.add_argument('--checks', action='store_true', help='Also build a separate instrumentation APK for an emulator')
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
    if out == official:
        raise SystemExit('Choose a separate output path')
    import tempfile
    work.mkdir(parents=True, exist_ok=True)
    work = Path(tempfile.mkdtemp(prefix='car-', dir=work))

    bridge_dex = compile_bridge(work, sdk, bt, props, media_aar, core_aar, args.checks)
    unsigned = build_shell(work, apktool, official)
    assemble(unsigned, bridge_dex, bt, props, out)


def dex_classes(bt, classes, output, minimum):
    # Keep the d8.bat command below cmd.exe's 8191-character limit. Each
    # compilation unit gets its own input archive, isolated from host and tests.
    archive = output / 'input.jar'
    with zipfile.ZipFile(archive, 'w') as jar:
        for item in sorted(classes.rglob('*.class')):
            jar.write(item, item.relative_to(classes).as_posix())
    run([bt / 'd8.bat', '--min-api', str(minimum), '--output', output, archive])


def compile_bridge(work, sdk, bt, props, media_aar, core_aar, checks):
    # Compile the self-contained bridge dex (support-v4 compat classes are supplied by the host APK).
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
    shared = REPO / 'android/app/src/main/java/com/cvencent/fnmusic/zeekr/car'
    sources.extend(str(shared / name) for name in ('fnos/LrcParser.java', 'fnos/Track.java', 'playback/VoiceQuery.java'))
    classpath = os.pathsep.join([str(sdk / "platforms/android-35/android.jar")] + [str(j) for j in jars])
    run(["javac", "--release", "8", "-encoding", "UTF-8", "-cp", classpath, "-d", classes] + sources)
    dex_classes(bt, classes, dexout, 24)
    bridge_dex = dexout / "classes.dex"
    # Compile tests against these classes before the lengthy host rebuild.
    if checks:
        build_checks(work, sdk, bt, props, classpath, classes)
    return bridge_dex


def assemble(unsigned, bridge_dex, bt, props, out):
    insert_dex(unsigned, bridge_dex)
    aligned = unsigned.parent / "aligned.apk"
    run([bt / "zipalign.exe", "-f", "-P", "16", "4", unsigned, aligned])
    sign(bt, props, aligned, out)


def verify_input(official):
    if hashlib.sha256(official.read_bytes()).hexdigest() != '784366596a73919a7867a9ed67f3f1ca862bf5e76da8c30558489894a805a838':
        raise SystemExit('This adapter requires FN Music 1.1.3 build 113016 (verified input).')


def build_shell(work, apktool, official):
    # The unchanged host can be built independently of the Java adapter.
    verify_input(official)
    # Decode only the official Android shell.
    decoded = work / "app"
    run(["java", "-jar", apktool, "d", "-f", "-o", decoded, official])

    # Draw Android controls while the Flutter surface is warming up on cold start.
    delegate = decoded / 'smali_classes2/io/flutter/embedding/android/FlutterActivityAndFragmentDelegate.smali'
    patch(delegate, '    invoke-direct {p0, p1}, Lio/flutter/embedding/android/FlutterActivityAndFragmentDelegate;->delayFirstAndroidViewDraw(Lio/flutter/embedding/android/FlutterView;)V', '    nop    # draw the native pane immediately')
    patch(decoded / 'apktool.yml', '  versionCode: 113016', '  versionCode: 113029')
    patch(decoded / 'apktool.yml', '  versionName: 1.1.3', '  versionName: 1.1.3-drive.2.2.11')
    # Reflow stock pages at a readable size without scaling Android's window or input events.
    flutter = delegate.with_name('FlutterView.smali')
    ratio = '    iput v1, v0, Lio/flutter/embedding/engine/renderer/FlutterRenderer$ViewportMetrics;->devicePixelRatio:F'
    patch(flutter, ratio, '    invoke-static {p0, v1}, Lcom/cvencent/fnmusic/zeekr/oem/CarViewport;->density(Landroid/view/View;F)F\n'
          '    move-result v1\n' + ratio)
    # Only Flutter's CLICK branch. Keep Android feedback for the actual touch and
    # the original Flutter sound whenever the user operates the stock UI directly.
    platform = decoded / 'smali_classes2/io/flutter/plugin/platform/PlatformPlugin.smali'
    patch(platform, '    invoke-virtual {p1, v0}, Landroid/view/View;->playSoundEffect(I)V',
          '    invoke-static {p1, v0}, Lcom/cvencent/fnmusic/zeekr/oem/OemBridge;->flutterClick(Landroid/view/View;I)V')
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

    # The stock Android mapper ignores structured extras. Preserve only a timed
    # lyric payload for the same item, leaving all scalar mappings intact.
    nested = '    .line 237\n    :cond_12\n    instance-of v7, v6, Ljava/lang/Double;'
    patch(audio_smali, nested, nested.replace('    instance-of',
          '    invoke-static {v10, v5, v6}, Lcom/cvencent/fnmusic/zeekr/oem/NativeLyrics;->preserve(Landroid/support/v4/media/MediaMetadataCompat$Builder;Ljava/lang/String;Ljava/lang/Object;)V\n    instance-of'))
    built = '    .line 182\n    move-result-object v0\n\n    .line 183\n    return-object v0'
    patch(audio_smali, built, built.replace('    return-object v0',
        '    invoke-static {v0}, Lcom/cvencent/fnmusic/zeekr/oem/OemBridge;->quiet(Landroid/app/Notification;)V\n    return-object v0'))
    destroy = '.method public onDestroy()V\n    .locals 4'
    patch(audio_smali, destroy, destroy + '\n    invoke-static {p0}, Lcom/cvencent/fnmusic/zeekr/oem/OemBridge;->release(Ljava/lang/Object;)V')
    manifest = decoded / "AndroidManifest.xml"
    text = manifest.read_text(encoding="utf-8")
    # The head unit renders the lyric overlay through its media center.
    text = text.replace('<uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW"/>', '')
    if 'android.permission.SYSTEM_ALERT_WINDOW' in text:
        raise SystemExit('Unexpected overlay permission declaration')
    for screen in ('SplashActivity', 'MainActivity'):
        activity = app_smali.with_name(screen + '.smali')
        # Both Android hosts request portrait at runtime, including via the Flutter plugin.
        body = activity.read_text(encoding='utf-8')
        if '.method public setRequestedOrientation(I)V' in body:
            raise SystemExit('Unexpected orientation implementation')
        body += '''
.method public setRequestedOrientation(I)V
    .locals 0
    const/4 p1, 0x6
    invoke-super {p0, p1}, Landroid/app/Activity;->setRequestedOrientation(I)V
    return-void
.end method
'''
        if screen == 'MainActivity':
            if '.method public onBackPressed()V' in body:
                raise SystemExit('Unexpected host back implementation')
            if '.method public dispatchTouchEvent(' in body:
                raise SystemExit('Unexpected host touch implementation')
            body += '''
.method public dispatchTouchEvent(Landroid/view/MotionEvent;)Z
    .locals 1
    invoke-static {p0, p1}, Lcom/cvencent/fnmusic/zeekr/oem/OriginalControls;->observe(Landroid/app/Activity;Landroid/view/MotionEvent;)V
    invoke-super {p0, p1}, Lcom/trim/trim_base_plugin/orientation/OrientationFlutterActivity;->dispatchTouchEvent(Landroid/view/MotionEvent;)Z
    move-result v0
    return v0
.end method

.method public onBackPressed()V
    .locals 1
    invoke-static {p0}, Lcom/cvencent/fnmusic/zeekr/oem/OemBridge;->back(Landroid/app/Activity;)Z
    move-result v0
    if-eqz v0, :host_back
    return-void
    :host_back
    invoke-super {p0}, Lcom/trim/trim_base_plugin/orientation/OrientationFlutterActivity;->onBackPressed()V
    return-void
.end method
'''
        activity.write_text(body, encoding='utf-8')
        name = 'android:name="com.trim.music.' + screen + '"'
        text = text.replace(name, name + ' android:screenOrientation="sensorLandscape"', 1)
    text = text.replace('<queries>', '<queries>\n        <package android:name="com.zeekr.mediacenter"/>'
                        '\n        <package android:name="com.android.systemui"/>'
                        '\n        <intent><action android:name="android.intent.action.MAIN"/>'
                        '<category android:name="android.intent.category.HOME"/></intent>', 1)
    text = text.replace('</application>', '<activity android:exported="false" android:screenOrientation="sensorLandscape" android:theme="@android:style/Theme.Translucent.NoTitleBar" android:name="com.cvencent.fnmusic.zeekr.oem.Picker"/>\n    </application>', 1)
    voice = ('<activity android:name="com.cvencent.fnmusic.zeekr.oem.OemBridge$VoiceEntry" '
             'android:theme="@android:style/Theme.NoDisplay" android:exported="true" android:noHistory="true" '
             'android:taskAffinity="" android:excludeFromRecents="true">'
             '<intent-filter><action android:name="android.media.action.MEDIA_PLAY_FROM_SEARCH"/>'
             '<action android:name="android.intent.action.MEDIA_SEARCH"/>'
             '<category android:name="android.intent.category.DEFAULT"/></intent-filter></activity>')
    text = text.replace('</application>', voice + '\n    </application>', 1)
    receiver = ('<receiver android:name="com.cvencent.fnmusic.zeekr.oem.OemBridge$Recovery" '
                'android:exported="false"><intent-filter>'
                '<action android:name="com.trim.music.action.OEM_RECOVER"/>'
                '</intent-filter></receiver>')
    text = text.replace('</application>', receiver + '\n    </application>', 1)
    shutil.copyfile(ROOT / 'assets/road.png', decoded / 'assets/zeekr-road.png')
    meta = '<meta-data android:name="ZeekrMediaClientSupport" android:resource="@xml/zeekr_media_config" />'
    if meta not in text:
        idx = text.index("<application ")
        end = text.index(">", idx) + 1
        text = text[:end] + "\n    " + meta + text[end:]
        manifest.write_text(text, encoding="utf-8")

    provider = (
        '<provider android:name="com.cvencent.fnmusic.zeekr.oem.CoverProvider" '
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

    unsigned = work / "unsigned.apk"
    run(["java", "-jar", apktool, "b", "-f", "-o", unsigned, decoded])
    return unsigned


def build_checks(work, sdk, bt, props, classpath, classes):
        checks = work / 'checks'
        checks.mkdir(exist_ok=True)
        test_classes = checks / 'classes'
        test_classes.mkdir(exist_ok=True)
        android = sdk / 'platforms/android-35/android.jar'
        run(['javac', '--release', '8', '-encoding', 'UTF-8', '-cp', classpath + os.pathsep + str(classes), '-d', test_classes] + sorted(str(p) for p in (ROOT / 'checks').glob('*.java')))
        dex_classes(bt, test_classes, checks, 26)
        test = checks / 'test.apk'
        run([bt / 'aapt2.exe', 'link', '-I', android, '--manifest', ROOT / 'checks/AndroidManifest.xml', '-o', test])
        with zipfile.ZipFile(test, 'a') as z:
            z.write(checks / 'classes.dex', 'classes.dex')
        sign(bt, props, test, work / 'checks.apk')


def sign(bt, props, aligned, out):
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
