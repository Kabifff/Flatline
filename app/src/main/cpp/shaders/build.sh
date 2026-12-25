#!/bin/sh
# Regenerates the compiled shaders. Usage: ANDROID_NDK=/path/to/ndk ./build.sh
set -e; cd "$(dirname "$0")"
for f in full.vert march.frag mesh.vert mesh.frag rays.comp check.comp; do
  "$ANDROID_NDK"/shader-tools/*/glslc -O --target-env=vulkan1.2 -mfmt=num "$f" -o "$f.inc"
done
