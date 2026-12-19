#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
version="$(cat VERSION)"
mkdir -p dist

"${MVN:-mvn}" -B clean package
cp "bukkit/target/checkhacks-bukkit-${version}.jar" dist/
"${GRADLE:-./gradlew}" --no-daemon :fabric:remapJar
python3 scripts/minecraft-build.py
cargo build --locked --manifest-path pumpkinmc/Cargo.toml --release --target wasm32-wasip3
cp "${CARGO_TARGET_DIR:-pumpkinmc/target}/wasm32-wasip3/release/checkhacks_pumpkinmc.wasm" \
    "dist/checkhacks-pumpkinmc-${version}.wasm"

for minecraft in 1.21.11 26.1 26.1.1 26.1.2 26.2 26.3 26.4; do
    test -s "dist/checkhacks-fabric-${version}+mc${minecraft}.jar"
done
test -s "dist/checkhacks-neoforge-${version}+mc26.4.jar"
test -s "dist/checkhacks-pumpkinmc-${version}.wasm"
