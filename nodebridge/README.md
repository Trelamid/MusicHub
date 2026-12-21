# :nodebridge (EXPERIMENTAL)

Embedded Node.js 24.22.1 (**arm64-v8a only**) with a Kotlin/JNI JSON bridge.
Built from the [nodejs-mobile fork's v24.22.1-0 prerelease](https://github.com/fogtape/nodejs-mobile/releases/tag/v24.22.1-0),
using the full Android build and matching Android NDK r27d (`27.3.13750724`).
The original nodejs-mobile project does not publish Node 22+ Android binaries.

**Off by default.** Enable with `-Pmusichub.nodeRuntime=true`; otherwise no native code is built,
no libnode is downloaded and `BuildConfig.NODE_RUNTIME_EXPERIMENTAL` is `false`
(`NodeBridge.start()` then returns `false`).

## Usage
```kotlin
val node = NodeBridge(context)
node.onMessage = { channel, json -> /* main thread */ }
node.start("/abs/path/script.js"); node.postJson("ping", """{"a":1}""")
node.restart(); node.stop()
```
```js
bridge.on('ping', (obj) => bridge.send('pong', { ok: true }));
```

## Design notes
- `node::Start()` is once-per-process and `process.exit()` ends the process, so Node runs in the
  `:node` process (`NodeRuntimeService`, Messenger IPC). `stop()` sends the reserved `__stop`
  message (JS exits), then the process is recycled; `restart()` = stop + start.
- libnode.so is fetched by `:nodebridge:fetchLibnode` (SHA-256 pinned archive), never committed.
  The cache is keyed by version and archive digest, so upgrading never reuses the 18.20.4 runtime.
  Only the ARM64 library and flat Node headers are extracted. The full download is about 113 MB
  (includes other ABIs; those libraries are not packaged into MusicHub).
- libnode links `libc++_shared.so`, so the bridge uses `-DANDROID_STL=c++_shared`.
- Reserved channels: `__stop` (Kotlin→JS), `__error` (JS→Kotlin).

## Known limitations
- The fork's build uses 16 KB linker page alignment. Loading the supplied library on a 16 KB device
  has not been verified by MusicHub.
- x86/x86_64/armeabi-v7a are unsupported; enabling the flag on them fails at runtime.
- This upgrade has not yet been verified by a native build or on an Android device. The
  `NodeRuntimeSmokeTest` checks the actual runtime version and bidirectional JSON bridge when enabled.
