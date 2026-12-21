import { execSync } from "node:child_process";
import { existsSync, mkdirSync, copyFileSync } from "node:fs";
import esbuild from "esbuild";

const TAG = "2.0.2";
const VENDOR = "vendor";
const OUT = "../../app/src/main/assets/potoken/generator.bundle.js";

// 1. Вендорим исходники bgutil
if (!existsSync(`${VENDOR}/server/src/session_manager.ts`)) {
  mkdirSync(VENDOR, { recursive: true });
  execSync(
    `curl -sL https://codeload.github.com/Brainicism/bgutil-ytdlp-pot-provider/tar.gz/refs/tags/${TAG} | tar xz -C ${VENDOR} --strip-components=1`,
    { stdio: "inherit" }
  );
}

// 2. Стабы: canvas (проверяем, обращается ли к нему jsdom — лог в console.warn),
//    xhr-sync-worker и опциональные нативные зависимости ws.
const stubs = {
  name: "stubs",
  setup(build) {
    build.onResolve({ filter: /^canvas$/ }, () => ({ path: "canvas", namespace: "stub" }));
    build.onResolve({ filter: /xhr-sync-worker\.js$/ }, () => ({ path: "xhr", namespace: "stub" }));
    build.onResolve({ filter: /^(bufferutil|utf-8-validate)$/ }, (a) => ({ path: a.path, namespace: "stub" }));
    build.onLoad({ filter: /.*/, namespace: "stub" }, (a) => ({
      loader: "js",
      contents:
        a.path === "canvas"
          ? `module.exports = new Proxy({}, { get(_, p) { console.warn("[canvas-stub] доступ к canvas." + String(p)); return undefined; } });`
          : `module.exports = {};`,
    }));
  },
};

await esbuild.build({
  entryPoints: ["adapter.js"],
  bundle: true,
  platform: "node",
  target: "node24",
  format: "cjs",
  outfile: "dist/generator.bundle.js",
  plugins: [stubs],
  banner: {
    js:
      "// bgutil-ytdlp-pot-provider 2.0.2 (GPL-3.0) + protocol-v1 adapter. Node >= 24, arm64.\n" +
      "// canvas: заменён стабом; результат проверки — см. tools/potoken-bundle/README заметку после smoke.\n",
  },
  logLevel: "info",
});

mkdirSync("../../app/src/main/assets/potoken", { recursive: true });
copyFileSync("dist/generator.bundle.js", OUT);
console.log("OK ->", OUT);
