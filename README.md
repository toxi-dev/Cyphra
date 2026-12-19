# Cyphra Public 0.8.2 for Android

This is the corresponding Android integration source for the APK listed in BUILD-MATRIX.json. See LICENSE and android/THIRD_PARTY_NOTICES.md for license and source references. GeckoView's locked upstream revision and overlay inputs are in android/engine-lock.json and android/engine-patches.

Use JDK 21, the pinned Android SDK shown in android/app/build.gradle, and the Gradle wrapper in android. From android, run ./gradlew :app:assemblePublicDebug for a local development build. Public update signing keys are not distributed. Debug builds do not replace an installed production copy.
