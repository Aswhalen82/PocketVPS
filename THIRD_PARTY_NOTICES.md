# Third-Party Notices

PocketVPS bundles the following open-source components to support optional **Non-Root (`PRoot`)** execution and archive extraction:

## PRoot & Loader (`app/src/main/jniLibs/{arm64-v8a,x86_64}/libproot*.so`)
- **Upstream PRoot source**: `termux/proot` (commit `52d65a4dc140ca554d241a1438ddd4f6b00c9813`, **GPL-2.0**)
- **Statically linked `talloc`**: version `2.5.0` (**LGPL-3.0**)
- **Prebuilt Android binaries & corresponding source tarballs**: [`sorsama/dsh-mobile-runtime` release `2026.11.26-2`](https://github.com/sorsama/dsh-mobile-runtime/releases/tag/2026.11.26-2)
  - `android-arm64-v8a-libproot.so`
  - `android-arm64-v8a-libproot-loader.so`
  - `android-x86_64-libproot.so`
  - `android-x86_64-libproot-loader.so`
  - Exact GPL/LGPL source archives (`proot-source-52d65a4dc140ca554d241a1438ddd4f6b00c9813.tar.gz`, `talloc-source-2.5.0.tar.gz`) and `SHA256SUMS.txt` are hosted in that upstream release.

## Java Archive Libraries
- **Apache Commons Compress** (`org.apache.commons:commons-compress:1.27.1`) — **Apache License 2.0**
- **XZ for Java** (`org.tukaani:xz:1.10`) — **0BSD / Public Domain**
