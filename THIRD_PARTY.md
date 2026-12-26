# Third-party software

Flatline's own code is licensed under the [GNU General Public License, version 3](LICENSE). The app also contains the
libraries below. Their licenses are compatible with GPLv3. The GPL and Apache texts are inside the APK, in `assets/licenses`.

| Library | Used for | License |
|---|---|---|
| Jetpack Compose, Material 3, AndroidX Core and Activity, and the AndroidX libraries they need | User interface | [Apache 2.0](app/src/main/assets/licenses/Apache-2.0.txt) |
| Kotlin standard library and kotlinx libraries | Kotlin runtime | [Apache 2.0](app/src/main/assets/licenses/Apache-2.0.txt) |
| ZXing Core 3.5.3 (ZXing authors) | Offline QR codes | [Apache 2.0](app/src/main/assets/licenses/Apache-2.0.txt) |
| LLVM libc++ (from the Android NDK) | C++ runtime | Apache 2.0 with the [LLVM exception](https://llvm.org/LICENSE.txt) |

Used only to build or test, and not in the APK: Gradle and its wrapper (Apache 2.0), the Android Gradle plugin
(Apache 2.0), JUnit 4 (EPL 1.0), org.json (public domain) and Cloudflare Wrangler (MIT or Apache 2.0).

The app contains no advertising, analytics, Google Play services or other proprietary libraries.
