// Smoke-тест на desktop Node: подменяем bridge, грузим бандл, просим токен.
const handlers = new Map();
let resolveResult;
const result = new Promise((r) => (resolveResult = r));

global.bridge = Object.freeze({
  send(channel, obj) {
    if (channel === "potoken.ready") {
      console.log("[smoke] ready:", JSON.stringify(obj));
      dispatch();
    } else if (channel === "potoken.result") {
      resolveResult(obj);
    } else {
      console.log("[smoke] " + channel + ":", JSON.stringify(obj).slice(0, 200));
    }
  },
  on(channel, cb) {
    handlers.set(channel, cb);
  },
  off() {},
});

function dispatch() {
  handlers.get("potoken.generate")({
    version: 1,
    requestId: "smoke-1",
    videoId: "dQw4w9WgXcQ",
    contentBinding: "",
    binding: { kind: "VISITOR_DATA", value: "" }, // пусто -> сгенерирует сам
    visitorData: "",
    dataSyncId: null,
    session: { clientVersion: "2.20260817.01.00", authUser: "0" },
  });
}

require("./dist/generator.bundle.js");

result.then((r) => {
  if (r.ok) {
    console.log("[smoke] OK, token:", r.poToken.slice(0, 8) + "… expiresAt:", r.expiresAt);
    process.exit(0);
  } else {
    console.error("[smoke] FAIL:", JSON.stringify(r.error));
    process.exit(1);
  }
});
