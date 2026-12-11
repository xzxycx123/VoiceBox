"""Build the VoiceBox debug APK with local Android SDK tools."""

import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET
from zipfile import ZIP_DEFLATED, ZipFile


ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app"
MAIN = APP / "src/main"
BUILD_TOOLS = "36.0.0"
GRADLE = (APP / "build.gradle").read_text(encoding="utf-8")


def setting(name):
    match = re.search(rf"^\s*{name}\s+['\"]?([\w.]+)", GRADLE, re.MULTILINE)
    if not match:
        raise ValueError(f"Missing {name} in app/build.gradle")
    return match.group(1)


def run(*command):
    subprocess.run([str(arg) for arg in command], check=True)


def stage_audio(assets):
    audio = assets / "sound"
    audio.mkdir(parents=True)
    catalog = []
    for source in sorted((ROOT / "sound").glob("*/*.mp3")):
        identity = f"{source.parent.name}/{source.name}"
        filename = hashlib.sha256(identity.encode("utf-8")).hexdigest() + ".mp3"
        shutil.copyfile(source, audio / filename)
        catalog.append("\t".join((source.parent.name, source.stem, f"sound/{filename}")))
    (assets / "voices.tsv").write_text("\n".join(catalog), encoding="utf-8")
    return len(catalog)


def debug_keystore(jdk, build):
    key = Path.home() / ".android/debug.keystore"
    if not key.is_file():
        key.parent.mkdir(parents=True, exist_ok=True)
        run(jdk / "keytool.exe", "-genkeypair", "-keystore", key,
            "-storepass", "android", "-keypass", "android", "-alias", "androiddebugkey",
            "-dname", "CN=Android Debug,O=Android,C=US", "-keyalg", "RSA",
            "-keysize", "2048", "-validity", "10000")
    staged_key = build / "debug.keystore"
    shutil.copyfile(key, staged_key)
    return staged_key


def build():
    sdk_default = Path(os.environ.get("LOCALAPPDATA", "")) / "Android/Sdk"
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or sdk_default)
    tools = sdk / "build-tools" / BUILD_TOOLS
    sdk_jar = sdk / "platforms" / f"android-{setting('compileSdk')}" / "android.jar"
    jdk = Path(os.environ.get("JAVA_HOME", "")) / "bin"
    for required in (jdk / "javac.exe", sdk_jar, tools / "aapt2.exe",
                     tools / "zipalign.exe", tools / "lib/d8.jar", tools / "lib/apksigner.jar"):
        if not required.is_file():
            raise FileNotFoundError(f"Missing {required}. Check JAVA_HOME and ANDROID_HOME.")

    version = setting("versionName")
    output = ROOT / "dist" / f"VoiceBox-{version}.apk"
    output.parent.mkdir(exist_ok=True)
    workspace = APP / "build"
    workspace.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="sdk-build-", dir=workspace) as temporary:
        stage = Path(temporary)
        android_jar = stage / "android.jar"
        shutil.copyfile(sdk_jar, android_jar)
        assets = stage / "assets"
        count = stage_audio(assets)

        ET.register_namespace("android", "http://schemas.android.com/apk/res/android")
        manifest = ET.parse(MAIN / "AndroidManifest.xml")
        manifest.getroot().set("package", setting("applicationId"))
        manifest.write(stage / "AndroidManifest.xml", encoding="utf-8", xml_declaration=True)
        generated = stage / "generated"
        classes = stage / "classes"
        dex = stage / "dex"
        for directory in (generated, classes, dex):
            directory.mkdir()

        resources = stage / "resources.zip"
        resources_apk = stage / "resources.apk"
        run(tools / "aapt2.exe", "compile", "--dir", MAIN / "res", "-o", resources)
        run(tools / "aapt2.exe", "link", "-I", android_jar, "--manifest", stage / "AndroidManifest.xml",
            "-A", assets, "--java", generated, "--min-sdk-version", setting("minSdk"),
            "--target-sdk-version", setting("targetSdk"), "--version-code", setting("versionCode"),
            "--version-name", version, "-0", "mp3", "-o", resources_apk, resources)

        run(jdk / "javac.exe", "-encoding", "UTF-8", "--release", "17", "-classpath", android_jar,
            "-d", classes, *(MAIN / "java").rglob("*.java"), *generated.rglob("*.java"))
        classes_jar = stage / "classes.jar"
        with ZipFile(classes_jar, "w", ZIP_DEFLATED) as jar:
            for entry in classes.rglob("*.class"):
                jar.write(entry, entry.relative_to(classes))
        run(jdk / "java.exe", "-cp", tools / "lib/d8.jar", "com.android.tools.r8.D8", "--debug",
            "--min-api", setting("minSdk"), "--lib", android_jar, "--output", dex, classes_jar)

        unsigned = stage / "unsigned.apk"
        with ZipFile(resources_apk) as resources_zip, ZipFile(unsigned, "w") as apk:
            for entry in resources_zip.infolist():
                apk.writestr(entry.filename, resources_zip.read(entry), compress_type=entry.compress_type)
            for entry in dex.glob("*.dex"):
                apk.write(entry, entry.name, compress_type=ZIP_DEFLATED)
        aligned = stage / "aligned.apk"
        signed = stage / "signed.apk"
        run(tools / "zipalign.exe", "-f", "4", unsigned, aligned)
        signer = (jdk / "java.exe", "-jar", tools / "lib/apksigner.jar")
        run(*signer, "sign", "--v4-signing-enabled", "false", "--ks", debug_keystore(jdk, stage),
            "--ks-pass", "pass:android", "--key-pass", "pass:android", "--out", signed, aligned)
        run(*signer, "verify", "--verbose", signed)
        os.replace(signed, output)
    print(f"Built {output} with {count} bundled clips")


if __name__ == "__main__":
    build()
