// Адаптер протокола v1 (см. app/src/main/assets/potoken/README.md)
// Глобал `bridge` предоставляется нативным мостом (preload). Не логируем
// токены целиком, credentials через мост не ходят.
import { SessionManager } from "./vendor/server/src/session_manager";

const sm = new SessionManager(false); // debug/log выключены, warn/error остаются
let queue = Promise.resolve();

function reply(obj) {
  bridge.send("potoken.result", obj);
}

async function handle(req) {
  const requestId = req && typeof req.requestId === "string" ? req.requestId : "";
  try {
    if (!req || req.version !== 1) throw new Error("unsupported request version");
    // contentBinding: значение binding (VISITOR_DATA или DATA_SYNC_ID).
    // Пустое значение -> undefined: SessionManager сам сгенерирует visitorData.
    const contentBinding =
      (req.binding && typeof req.binding.value === "string" && req.binding.value) ||
      (typeof req.contentBinding === "string" && req.contentBinding) ||
      undefined;

    const r = await sm.generatePoToken(contentBinding);
    const expiresAt = Math.floor(r.expiresAt.getTime() / 1000);
    console.log("[potoken] minted " + r.poToken.slice(0, 8) + "… ttl=" +
      (expiresAt - Math.floor(Date.now() / 1000)) + "s");
    reply({
      version: 1,
      requestId,
      ok: true,
      poToken: r.poToken,
      binding: req.binding,
      expiresAt,
    });
  } catch (e) {
    // SESSION_EXPIRED / TOKEN_REJECTED определяет Kotlin-сторона;
    // здесь любая ошибка генерации -> GENERATION_FAILED.
    console.warn("[potoken] generation failed: " + ((e && e.message) || String(e)));
    reply({ version: 1, requestId, ok: false, error: { code: "GENERATION_FAILED" } });
  }
}

// Регистрируем обработчик ДО отправки ready (требование протокола).
// Запросы сериализуются; процесс живёт и ждёт следующие запросы.
bridge.on("potoken.generate", (req) => {
  queue = queue.then(() => handle(req));
});

bridge.send("potoken.ready", { version: 1 });
