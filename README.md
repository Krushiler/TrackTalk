This is a Kotlin Multiplatform project targeting Android, iOS, Web, Server.

* [/app/iosApp](./app/iosApp/iosApp) contains an iOS application. Even if you’re sharing your UI with Compose Multiplatform,
  you need this entry point for your iOS app. This is also where you should add SwiftUI code for your project.

* [/app/shared](./app/shared/src) is for code that will be shared across your Compose Multiplatform applications.
  It contains several subfolders:
  - [commonMain](./app/shared/src/commonMain/kotlin) is for code that’s common for all targets.
  - Other folders are for Kotlin code that will be compiled for only the platform indicated in the folder name.
    For example, if you want to use Apple’s CoreCrypto for the iOS part of your Kotlin app,
    the [iosMain](./app/shared/src/iosMain/kotlin) folder would be the right place for such calls.
    Similarly, if you want to edit the Desktop (JVM) specific part, the [jvmMain](./app/shared/src/jvmMain/kotlin)
    folder is the appropriate location.

* [/core](./core/src) is for the code that will be shared between all targets in the project.
  The most important subfolder is [commonMain](./core/src/commonMain/kotlin). If preferred, you
  can add code to the platform-specific folders here too.

* [/server](./server/src/main/kotlin) is for the Ktor server application.

### Running the apps

Use the run configurations provided by the run widget in your IDE's toolbar. You can also use these commands and options:

- Android app: `./gradlew :app:androidApp:assembleDebug`
- Server: `./gradlew :server:run`
- Web app:
  - Wasm target (faster, modern browsers): `./gradlew :app:webApp:wasmJsBrowserDevelopmentRun`
  - JS target (slower, supports older browsers): `./gradlew :app:webApp:jsBrowserDevelopmentRun`
- iOS app: open the [/app/iosApp](./app/iosApp) directory in Xcode and run it from there.

Interactive maps on the web require the JS target and WebGL 2. TrackTalk uses MapLibre Compose 0.20.0 for browser maps.

For local web sign-in, start `./gradlew :server:run` alongside either web task. The web development server runs on port `8081` and proxies API and WebSocket requests to `http://127.0.0.1:8080`. Set `TRACKTALK_WEB_API_TARGET` when launching the web task if your API runs at a different origin.

For local chat testing, set `TRACKTALK_API_BASE_URL` in the iOS Xcode scheme to point at a reachable HTTPS TrackTalk API. Web uses its serving origin for API and WebSocket requests. Serve the Web build and API behind the same origin, using HTTPS or localhost for microphone access.

### Deploying the server with Docker

On the Linux deployment host, copy `server/.env.example` to `server/.env` and set `JWT_SECRET`, `DATABASE_URL`, and the S3 endpoint and credentials. If you already have a production env file, keep its existing values and add `S3_CHAT_BUCKET` as needed. Compose uses host networking, so endpoints on the host can use `localhost`. TrackTalk listens on port 8000.

Run these commands from the repository root. Docker builds the server from source using JDK 21.

```sh
docker compose -f server/docker-compose.yml up --build -d --wait
curl -fsS http://127.0.0.1:8000/health
```

The production server stores chat attachments in the private `S3_CHAT_BUCKET` bucket. Give the configured S3 credentials read, write, and delete access to that bucket, and allow a 51 MiB request body through the reverse proxy for chat uploads. Deploy the server with the updated database schema before rolling out the clients.

Voice messages are stored as AAC audio in M4A files. The server image includes FFmpeg and FFprobe to validate voice uploads and convert browser recordings when needed. For a server run directly on your machine, install both tools and make them available on `PATH`.

### Redis for online status

Compose starts Redis on `127.0.0.1:6379`. Set `REDIS_URL=redis://127.0.0.1:6379` in an existing `server/.env` to enable it. For a directly run server, use the same setting with a local Redis instance or supply your Redis endpoint. When the setting is empty or Redis is unavailable, friend presence uses the server's local WebSocket connections.

TrackTalk batches Redis lookups for accepted friends. Connected users on other server processes are refreshed every five seconds, and their presence expires within 30 seconds if a process stops renewing it.

### Android APK downloads from Web

1. Build the signed APK for the production backend with `./gradlew :app:androidApp:assembleBackendRelease`. The output is under `app/androidApp/build/outputs/apk/backend/release/`.
2. Publish the APK at a public URL. For example, copy it beside the deployed web `index.html` as `tracktalk.apk`. Configure the host to serve it as `application/vnd.android.package-archive` with `Content-Disposition: attachment; filename="TrackTalk.apk"`.
3. Set the `tracktalk-download-url` meta tag in the deployed `index.html` to `./tracktalk.apk` or to the full HTTPS URL of the APK. The JavaScript and Wasm builds both use this setting for the sign-in and profile download buttons. Leave it empty to hide the buttons.

### Running tests

Use the run button in your IDE's editor gutter, or run tests using Gradle tasks:

- Android tests: `./gradlew :app:shared:testAndroidHostTest`
- Server tests: `./gradlew :server:test`
- Web tests:
  - Wasm target: `./gradlew :app:shared:wasmJsTest`
  - JS target: `./gradlew :app:shared:jsTest`
- iOS tests: `./gradlew :app:shared:iosSimulatorArm64Test`
