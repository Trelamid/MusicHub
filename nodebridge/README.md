# :nodebridge (EXPERIMENTAL)

Embedded Node.js (nodejs-mobile v18.20.4, **arm64-v8a only**) with a Kotlin/JNI JSON bridge.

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
- libnode links `libc++_shared.so`, so the bridge uses `-DANDROID_STL=c++_shared`.
- Reserved channels: `__stop` (Kotlin→JS), `__error` (JS→Kotlin).

## Known limitations
- Upstream libnode.so has 4 KB LOAD alignment: it will not load on devices using 16 KB pages.
- x86/x86_64/armeabi-v7a are unsupported; enabling the flag on them fails at runtime.
- Not yet exercised on a device/emulator: only compile, link and the JS side (host node) were checked.
