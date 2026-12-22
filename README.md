# Oběhy for Android

The native Oběhy app: international journey planning through MOTIS ([Transitous](https://transitous.org)
or motis.obehy.cz), with every Czech leg enriched by the [Oběhy](https://obehy.cz) API (live
delays, vehicles, compositions, alerts). See [PLAN.md](PLAN.md) for the architecture and milestones.

## Modules

| Module | What |
|---|---|
| `app` | Activity, Hilt application, the adaptive navigation shell |
| `core:model` | Plain Kotlin domain types (settings, leg enrichment) |
| `core:network` | Ktor clients and DTOs for MOTIS and the Oběhy API (JVM, unit-tested with recorded answers) |
| `core:data` | Repositories, DataStore settings, Hilt bindings |
| `core:ui` | The design system: Material 3 Expressive theme in the Oběhy brand, spacing/size tokens, `ObehyScreen`, shared components |
| `feature:onboarding` | First-start choice of mode; Settings |
| `feature:planner` | Journey search, results and the journey under way |
| `feature:trip` | Trip detail |
| `feature:map` | The live map: Oběhy's vehicles, or MOTIS railviz where the server has it |
| `core:map` | The MapLibre maps (route and live), drawn in the web app's map style |
| `lint-rules` | Android Lint checks that keep colours, type, sizes, shapes and text out of everything but `core:ui` |

Build configuration lives in the convention plugins under `build-logic/`; versions in
`gradle/libs.versions.toml`. Strings ship in English (`values`) and Czech (`values-cs`).

The rules for working on the app (module boundaries, the design system, writing screens and copy) are in
[CLAUDE.md](CLAUDE.md).

## Build

JDK 21+ (Android Studio's bundled Java works) and the Android SDK (platform 37.2). Put `sdk.dir=...` in `local.properties` if
`ANDROID_HOME` is not set.

```bash
./gradlew spotlessCheck
./gradlew testDebugUnitTest :core:model:test :core:network:test :lint-rules:test lintDebug assembleDebug
```

## Licence

Oběhy for Android is free software under the [GNU General Public License](LICENSE), version 3 only
(`GPL-3.0-only`).

You're welcome to fork and rebrand this. The Oběhy name, logo and symbol are not covered by the
licence, so please use your own.

Other people's work in the app (logos, the font, libraries) stays under its own licence; the app
lists it under About. The names and logos of the data's sources belong to their owners.
