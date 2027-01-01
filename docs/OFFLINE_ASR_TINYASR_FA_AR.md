# Offline ASR integration plan for Darsyar (Persian + Arabic)

## Scope and safety boundary

This work is isolated on `feature/offline-asr-tinyasr-fa-ar`, created from `main`.
Do not merge this branch into `main` without a separate review and explicit approval.

The first integration stage must not modify Firebase, Firestore rules, repositories,
Room entities, lecture publishing, authentication, cloud sync, or the existing
Gemini/Groq/Speechmatics services. The online transcription path remains available
as a fallback and must not be removed.

## Verified upstream interface

Upstream: https://github.com/dkaraush/tinyasr
License: Apache-2.0
Integration contract: https://github.com/dkaraush/tinyasr/blob/main/INTEGRATION.md

The upstream library is Rust and exposes a C API. Android ARM64 build:

```sh
cargo build --release --features c-api --target aarch64-linux-android
```

The Android integration links `libtinyasr.a` and includes `tinyasr.h` and
`tinylid.h` through a small JNI bridge.

Audio supplied to TinyASR must be mono, 16 kHz, float PCM in [-1, 1].
Recognition calls are blocking and must run off the Android main thread.
The model uses about 120 MiB RAM while loaded. Model files are separate from
the library and must not be bundled into the base APK.

## Languages and model assets

The upstream models manifest currently lists:
- Persian: `fa`, model file `fa.tzf.gz`
- Arabic: `ar` and regional variants, model file `ar.tzf.gz`
- Language identification helper: `tinylid.bin.gz`
- Voice activity detection helper: `silero_vad.onnx.gz`
- Optional paragraph helper: `tinypar.tpar.gz`

Resolve model versions against `tinyasr_version()`; never load a model whose
manifest version is newer than the linked library. Download to a temporary file,
verify/decompress, then atomically rename. Keep the previous valid model until
the replacement has loaded successfully. Do not fetch model assets on every
transcription.

## Mixed Persian-Arabic speech

TinyASR accepts exactly one language code per recognition session/file. It does
not automatically switch languages inside a single session. Tinylid chooses one
candidate language from audio, but its documentation warns that very short
initial speech is unreliable and its top candidate may still be wrong.

Initial safe behavior:
1. Offer explicit Persian, Arabic, and Auto modes.
2. In Auto mode, detect from a sufficiently long speech sample, using only
   downloaded candidates and a persisted last-known-language fallback.
3. Show the selected language and allow one-tap correction.
4. For mixed speech, evaluate chunk-level language detection and replay of
   buffered audio before enabling automatic switching. Short Arabic quotations
   inside Persian speech must not be silently discarded or forcibly rewritten.
5. Preserve raw recognized text. Any later correction of Qur'anic verses or
   narrations belongs to a separate source-verification/editing stage.

## Android integration stages

1. Build and package the Rust static library for Android ARM64 in CI.
2. Add a JNI wrapper with explicit model/session/file lifecycle and native error
   propagation. Do not expose raw native pointers to UI code.
3. Add a model manager with version-aware downloads, integrity checks,
   atomic installation, cancellation, and storage accounting.
4. Convert recorded/imported audio to mono 16 kHz float PCM in bounded chunks.
5. Add file transcription first, then live streaming. Keep all inference off
   the main thread and release native resources deterministically.
6. Add UI language modes and mixed-language experiment only after the single
   language path passes device tests.

## Acceptance tests before connecting to lecture saving

- Persian-only lecture recording and imported M4A/WAV/MP3 test assets.
- Arabic-only recitation/lecture test assets.
- Persian lecture containing short Arabic verses and narrations.
- Long recording processed in bounded memory without loading the whole PCM file.
- Model missing, corrupt, incompatible-version, interrupted-download, and
  low-storage cases.
- Airplane-mode transcription after model installation.
- Existing online services still work when offline ASR is unavailable.
- No Firebase, Room schema, lecture data, or publishing behavior changes.

## Current status

This document records the verified integration contract and safe implementation
sequence. It does not claim that the JNI library, Android model manager, or
working offline transcription have been implemented yet.
