# Balaam's Donkey (`com.cor925.donkey`)

Shared, unobtrusive 3-tier AI assistant library for the Cor925 Android app suite (**Word**, **Salt**, **Coins/Centsible**, **Gauntlet**).

## Architecture

1. **Tier 1 — Built-in Search & Parse (`LocalIntentHandler`):** Instant offline deterministic lookups, quick commands, and grounded local RAG context retrieval.
2. **Tier 2 — On-Device AI (`OnDeviceEngine`):**
   - **`:engine-play`** — Gemini Nano via ML Kit GenAI Prompt (AICore) + MediaPipe `0.10.35` (`LlmInferenceSession`) running Gemma 3 1B (with optional Hugging Face token) or Qwen 2.5 0.5B (no account) or any imported `.task` file.
   - **`:engine-foss`** — Pure MIT `llama.cpp` JNI (`dev.ffmpegkit-maintained:llama-android`) running Gemma 3 1B GGUF with optional in-app download or local file import. Zero Google Play / Firebase / MediaPipe dependencies.
   - Includes **on-device tool calling** with **`ToolSelector`** (top-K tool routing by keywords so small models stay focused even across 4 apps) and **anti-stuck guardrails** (duplicate-call breaker, consecutive-error breaker, per-round timeout, and final-round force-answer).
3. **Tier 3 — Cloud API LLM (`:cloud`):** BYOK support for Claude, Gemini, OpenAI, DeepSeek, and Custom OpenAI-compatible endpoints (OpenRouter, Ollama, LM Studio). Off by default; asks explicit per-request permission showing what context will be sent unless the user enables **Turbo mode**.
4. **Cross-App Bridge (`:bridge`):** Signature-permission-protected on-device `ContentProvider` (`com.cor925.permission.DONKEY_BRIDGE`) allowing Cor925 apps to share opt-in read-only tool summaries (e.g. correlate Word reading streaks with Coins spending or Salt macros).

## Modules

| Module | Artifact | Purpose |
| :--- | :--- | :--- |
| `:core` | `com.cor925.donkey:core` | `DonkeyRouter`, `ToolSelector`, `DonkeySettingsRepository`, models & interfaces |
| `:cloud` | `com.cor925.donkey:cloud` | Zero-extra-dep BYOK cloud HTTP clients |
| `:bridge` | `com.cor925.donkey:bridge` | Cross-app `DonkeyBridgeProvider` + `DonkeyBridgeClient` |
| `:ui` | `com.cor925.donkey:ui` | `DonkeyIcons`, `DonkeyBottomSheet`, `DonkeySettingsScreen` |
| `:engine-play` | `com.cor925.donkey:engine-play` | AICore Gemini Nano + MediaPipe `.task` engine (Hilt auto-bound + consumer R8 rules) |
| `:engine-foss` | `com.cor925.donkey:engine-foss` | Pure MIT `llama.cpp` + Gemma GGUF engine (Hilt auto-bound + consumer R8 rules) |

## Using in Any Cor925 App (Word, Salt, Coins, Gauntlet)

### Option A — JitPack (tag `v0.1.0`)
```kotlin
// settings.gradle.kts
maven { url = uri("https://jitpack.io") }

// app/build.gradle.kts
implementation("com.github.Flexingg.balaams-donkey:core:v0.1.0")
implementation("com.github.Flexingg.balaams-donkey:cloud:v0.1.0")
implementation("com.github.Flexingg.balaams-donkey:bridge:v0.1.0")
implementation("com.github.Flexingg.balaams-donkey:ui:v0.1.0")
"playImplementation"("com.github.Flexingg.balaams-donkey:engine-play:v0.1.0")
"fossImplementation"("com.github.Flexingg.balaams-donkey:engine-foss:v0.1.0")
```

### Option B — Local Gradle Composite Build (fastest when iterating across apps)
```kotlin
// settings.gradle.kts
includeBuild("../balaams-donkey")

// app/build.gradle.kts
implementation("com.cor925.donkey:core")
implementation("com.cor925.donkey:cloud")
implementation("com.cor925.donkey:bridge")
implementation("com.cor925.donkey:ui")
"playImplementation"("com.cor925.donkey:engine-play")
"fossImplementation"("com.cor925.donkey:engine-foss")
```

### What Each App Implements (4 small classes)
1. `DonkeyAppProfile` — `appId`, `appName`, `systemPrompt`, and user-toggleable `contextScopes`.
2. `LocalIntentHandler` — Tier 1 instant search/parse + local RAG context builder.
3. `DonkeyToolExecutor` — app-local read & confirm-before-write tools (with `keywords` for `ToolSelector`) + `DonkeyBridgeClient` pass-through.
4. `DonkeyBridgeProvider` subclass — exposes opt-in read-only summaries to sibling Cor925 apps under `${applicationId}.donkey`.
