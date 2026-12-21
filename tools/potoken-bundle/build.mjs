import { execSync } from "node:child_process";
import { existsSync, mkdirSync, copyFileSync, readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { dirname, resolve } from "node:path";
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

// 2. jsdom читает CSS и ищет файл синхронного XHR worker по относительным путям.
//    В одном CJS-бандле этих файлов рядом нет. Сохраняем исходный CSS и код worker.
const require = createRequire(import.meta.url);
const syncWorkerFile = resolve(dirname(require.resolve("jsdom")), "jsdom/living/xhr/xhr-sync-worker.js");
const workerFlag = "musicHubSyncXhr";

function replaceRequired(source, pattern, replacement, description) {
  if (!pattern.test(source)) throw new Error(`jsdom: не найден ${description}; проверь версию зависимости`);
  return source.replace(pattern, () => replacement);
}

const jsdomResources = {
  name: "jsdom-resources",
  setup(build) {
    // css-tree's ESM entry loads JSON via createRequire(import.meta.url), which
    // breaks after conversion to CJS. Its own CJS exports use static require calls.
    build.onResolve({ filter: /^css-tree(?:\/.*)?$/ }, ({ path, resolveDir }) => ({
      path: require.resolve(path, { paths: [resolveDir] }),
    }));
    build.onLoad({ filter: /[\\/]jsdom[\\/]living[\\/]css[\\/]helpers[\\/]computed-style\.js$/ }, ({ path }) => {
      const css = readFileSync(resolve(dirname(path), "../../../browser/default-stylesheet.css"), "utf8");
      const source = replaceRequired(
        readFileSync(path, "utf8"),
        /const defaultStyleSheet = fs\.readFileSync\(\s*path\.resolve\(__dirname,\s*["']\.\.\/\.\.\/\.\.\/browser\/default-stylesheet\.css["']\),\s*\{\s*encoding:\s*["']utf-8["']\s*\}\s*\);/,
        `const defaultStyleSheet = ${JSON.stringify(css)};`,
        "загрузчик default-stylesheet.css"
      );
      return { contents: source, loader: "js", resolveDir: dirname(path) };
    });
    build.onLoad({ filter: /[\\/]jsdom[\\/]living[\\/]xhr[\\/]XMLHttpRequest-impl\.js$/ }, ({ path }) => {
      let source = replaceRequired(
        readFileSync(path, "utf8"),
        /const syncWorkerFile = require\.resolve\(["']\.\/xhr-sync-worker\.js["']\);/,
        "const syncWorkerFile = __filename;",
        "путь xhr-sync-worker.js"
      );
      // Worker запускает этот же бандл, но только его XHR-ветку, без Android preload/bridge.
      source = replaceRequired(
        source,
        /new Worker\(syncWorkerFile\)/,
        `new Worker(syncWorkerFile, { execArgv: [], workerData: { ${workerFlag}: true } })`,
        "создание XHR worker"
      );
      return { contents: source, loader: "js", resolveDir: dirname(path) };
    });
  },
};

// 3. Стабы: canvas (проверяем обращения через console.warn) и опциональные
//    нативные зависимости ws. XHR worker теперь включён в бандл без стаба.
const stubs = {
  name: "stubs",
  setup(build) {
    build.onResolve({ filter: /^canvas$/ }, () => ({ path: "canvas", namespace: "stub" }));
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
  stdin: {
    contents: `
      const { isMainThread, workerData } = require("node:worker_threads");
      if (!isMainThread && workerData?.${workerFlag} === true) {
        require(${JSON.stringify(syncWorkerFile)});
      } else {
        require("./adapter.js");
      }
    `,
    resolveDir: process.cwd(),
    sourcefile: "bundle-entry.js",
  },
  bundle: true,
  platform: "node",
  target: "node24",
  format: "cjs",
  outfile: "dist/generator.bundle.js",
  plugins: [jsdomResources, stubs],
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
