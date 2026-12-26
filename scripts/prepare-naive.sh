#!/usr/bin/env bash
# Package the official Android PIE. Never run downloaded code during preparation.
set -euo pipefail
cd "$(dirname "$0")/.."
version=v154.0.8037.49-5
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
while read -r abi digest; do
    file="naiveproxy-plugin-$version-$abi.apk"
    curl -fsSL --retry 3 --proto '=https' --proto-redir '=https' \
        "https://github.com/klzgrad/naiveproxy/releases/download/$version/$file" -o "$tmp/$file"
    printf '%s  %s\n' "$digest" "$tmp/$file" | shasum -a 256 -c -
    unzip -p "$tmp/$file" "lib/$abi/libnaive.so" > "$tmp/$abi.so"
    test -s "$tmp/$abi.so"
done <<'CHECKSUMS'
arm64-v8a 3a532e6894d87c1fca5c527d3598892627829c76cb5b75ed831555f384841bd0
armeabi-v7a 9acbf08afea2d35aad492d5312444b6aecd5fafa41f29d794d4821549f330da5
x86 82742a51d671778d264fefccd6834d40da94755f2eefb96a494fd2dc5b75fb61
x86_64 af3e8070e882f0008b6511394ae4d3737ece508e9b34abee94cb2f59ddb5e940
CHECKSUMS
for abi in arm64-v8a armeabi-v7a x86 x86_64; do
    mkdir -p "V2rayNG/app/libs/$abi"
    install -m 755 "$tmp/$abi.so" "V2rayNG/app/libs/$abi/libnaive.so"
done
