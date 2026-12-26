"""Check Gradle APK splits and universal APKs before distributing either flavor."""
from hashlib import sha256
import json
from pathlib import Path
import sys
from zipfile import ZipFile

APP = Path(__file__).resolve().parents[1] / "V2rayNG/app"
ABIS = {"arm64-v8a", "armeabi-v7a", "x86", "x86_64"}
LIBS = {"libgojni.so", "libhev-socks5-tunnel.so", "libhevsockstun.so", "libnaive.so"}


def verify(variant):
    directory = APP / "build/outputs/apk" / variant
    metadata = json.loads((directory / "output-metadata.json").read_text())
    remaining = ABIS | {"universal"}
    for output in metadata["elements"]:
        split = next((f["value"] for f in output["filters"] if f["filterType"] == "ABI"), "universal")
        if split not in remaining:
            raise ValueError(f"{variant}: duplicate or unknown split {split}")
        remaining.remove(split)
        expected = ABIS if split == "universal" else {split}
        apk = directory / output["outputFile"]
        with ZipFile(apk) as archive:
            packaged = {name.split("/")[1] for name in archive.namelist() if name.startswith("lib/") and name.endswith(".so")}
            if packaged != expected:
                raise ValueError(f"{apk}: ABIs {packaged}, expected {expected}")
            for abi in expected:
                for lib in LIBS:
                    if not archive.getinfo(f"lib/{abi}/{lib}").file_size:
                        raise ValueError(f"{apk}: empty {abi}/{lib}")
                original = (APP / "libs" / abi / "libnaive.so").read_bytes()
                if sha256(archive.read(f"lib/{abi}/libnaive.so")).digest() != sha256(original).digest():
                    raise ValueError(f"{apk}: NaiveProxy differs from the prepared binary for {abi}")
            if not archive.getinfo("assets/NaiveProxy-LICENSE.txt").file_size:
                raise ValueError(f"{apk}: missing NaiveProxy notice")
        print(f"OK {apk.name}")
    if remaining:
        raise ValueError(f"{variant}: missing splits {remaining}")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit("Expected variant directories such as playstore/debug fdroid/debug")
    for variant in sys.argv[1:]:
        verify(variant)
