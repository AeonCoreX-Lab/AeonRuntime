#!/usr/bin/env bash
# Builds the User-Mode Linux guest kernel for Android (arm64, static, bionic) from the arm64 UML port.
#
# The port is GPL-2.0 (Linux kernel). This script and the fragment next to it are AeonRuntime's own
# (Apache-2.0); no code from other Android UML projects is used. Build method follows the port's README:
# the same kernel tree builds against glibc or bionic, the only difference being the target triple.
#
# Usage:
#   NDK=/path/to/android-ndk-r27c engines/uml/build-uml.sh
#
# Environment:
#   NDK       (required) Android NDK root
#   UML_REPO  git URL of the port         (default: https://github.com/zalexdev/linux-um-arm64.git)
#   UML_REF   full commit SHA to build    (default: pinned below; branch um-arm64)
#   API       Android API level for the target triple (default 30)
#   JOBS      parallel make jobs          (default: nproc)
#   WORK      scratch directory           (default: ./work/uml)
#   OUT       output directory            (default: ./out)
#   STOP_AFTER=config  stop after configuring and checking the options (fast check, no compile)
#
# Output: $OUT/libaeon_uml.so   (a static ELF executable; named lib*.so so Android extracts it into the
#                                native library directory, the only place apps may execute files from)
#         $OUT/uml.config       (the exact .config used)
#         $OUT/uml-build.env    (what was built from what)
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${NDK:?set NDK to the Android NDK root}"
UML_REPO="${UML_REPO:-https://github.com/zalexdev/linux-um-arm64.git}"
UML_REF="${UML_REF:-32e5e10b81d8882bdaf77b71e4106a941840c750}"
API="${API:-30}"
JOBS="${JOBS:-$(nproc)}"
WORK="${WORK:-$PWD/work/uml}"
OUT="${OUT:-$PWD/out}"

TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64"
[ -x "$TC/bin/clang" ] || { echo "error: $TC/bin/clang not found; is NDK correct?" >&2; exit 2; }
case "$UML_REF" in
  [0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f]*) ;;
  *) echo "error: UML_REF must be a commit SHA (reproducible builds), got '$UML_REF'" >&2; exit 2 ;;
esac

log() { printf '\n=== %s\n' "$*"; }

log "Fetching $UML_REPO @ $UML_REF"
rm -rf "$WORK" && mkdir -p "$WORK" "$OUT"
git -C "$WORK" init -q
git -C "$WORK" remote add origin "$UML_REPO"
git -C "$WORK" fetch -q --depth 1 origin "$UML_REF"
git -C "$WORK" checkout -q FETCH_HEAD
HEAD_SHA="$(git -C "$WORK" rev-parse HEAD)"
echo "checked out $HEAD_SHA"
[ -f "$WORK/arch/um/configs/arm64_defconfig" ] || { echo "error: this tree has no arm64 UML defconfig" >&2; exit 3; }

# kbuild derives clang's --target from the CROSS_COMPILE basename, which is how the target triple is chosen.
# Host tools (fixdep, etc.) must run on this machine, so they use the system compiler.
MAKE_ARGS=(
  -C "$WORK"
  ARCH=um SUBARCH=arm64
  LLVM="$TC/bin/"
  CROSS_COMPILE="aarch64-linux-android${API}-"
  HOSTCC=gcc HOSTCXX=g++
)

log "Configuring (arm64_defconfig + aeon-uml.config)"
make "${MAKE_ARGS[@]}" defconfig
"$WORK/scripts/kconfig/merge_config.sh" -m -O "$WORK" "$WORK/.config" "$HERE/aeon-uml.config"
make "${MAKE_ARGS[@]}" olddefconfig

# Kconfig silently drops an option whose dependencies are unmet, so check what actually survived.
require() {
  if ! grep -q -x "$1" "$WORK/.config"; then
    echo "error: $1 is not in the final .config" >&2
    return 1
  fi
}
failed=0
for opt in CONFIG_STATIC_LINK=y CONFIG_UML_NET_VECTOR=y CONFIG_BLK_DEV_UBD=y; do
  require "$opt" || failed=1
done
if [ "$failed" -ne 0 ]; then
  echo "--- options that select MAY_HAVE_RUNTIME_DEPS (they make STATIC_LINK unavailable):" >&2
  grep -rn --include='Kconfig*' 'select MAY_HAVE_RUNTIME_DEPS' "$WORK" | head -20 >&2 || true
  echo "--- relevant .config lines:" >&2
  grep -E 'STATIC_LINK|MODULES|UML_NET|UML_SOUND|CONFIG_SOUND|MAY_HAVE' "$WORK/.config" >&2 || true
  exit 4
fi

if [ "${STOP_AFTER:-}" = "config" ]; then
  cp "$WORK/.config" "$OUT/uml.config"
  echo "STOP_AFTER=config: configuration is valid, not building. Final .config saved to $OUT/uml.config"
  exit 0
fi

log "Building with $JOBS job(s)"
make "${MAKE_ARGS[@]}" -j"$JOBS" 2>&1 | tail -n 400
BIN="$WORK/linux"
[ -f "$BIN" ] || { echo "error: build finished but $BIN is missing" >&2; exit 5; }

log "Installing artifact"
cp "$BIN" "$OUT/libaeon_uml.so"
chmod 755 "$OUT/libaeon_uml.so"
cp "$WORK/.config" "$OUT/uml.config"
{
  echo "UML_REPO=$UML_REPO"
  echo "UML_COMMIT=$HEAD_SHA"
  echo "NDK_VERSION=$(basename "$NDK")"
  echo "API=$API"
} > "$OUT/uml-build.env"

log "Checking the result"
python3 "$HERE/../verify_artifact.py" --abi arm64-v8a --page-size 16384 --static "$OUT/libaeon_uml.so"
echo "built $OUT/libaeon_uml.so"
