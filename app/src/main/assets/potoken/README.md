# Optional token generator bundle (protocol v1)

The application does not ship a generator. Supply a compatible, self-contained
CommonJS script at `app/src/main/assets/potoken/generator.bundle.js`.
The existing experimental runtime is enabled with
`-Pmusichub.nodeRuntime=true` (ARM64 only, Node.js 18.20.4). The default build
and a missing asset both return `RUNTIME_UNAVAILABLE` for authenticated
resolution. The public audio path does not use this runtime.

The bridge is already available as the global `bridge` object; no changes to
the native bridge are required. The bundle registers its request listener
before sending `bridge.send("potoken.ready", {version: 1})`.

Request channel: `potoken.generate`. Each object contains:

| Field | Type |
|---|---|
| version | number, 1 |
| requestId | opaque string, echoed unchanged |
| videoId, contentBinding | strings |
| binding | object with kind (VISITOR_DATA or DATA_SYNC_ID) and value |
| visitorData | string |
| dataSyncId | string or null |
| session | object with clientVersion and authUser strings |

Response channel: `potoken.result`. A successful response contains
`version: 1`, the original `requestId`, `ok: true`, `poToken` (string),
the original `binding` object, and `expiresAt` (Unix seconds) or `ttl`
(seconds from receipt). An error response contains `version: 1`,
the original `requestId`, `ok: false`, and `error: {code: string}`.
Recognized codes: SESSION_EXPIRED, GENERATION_FAILED, TOKEN_REJECTED,
RUNTIME_UNAVAILABLE. Unknown or invalid responses are generation failures.

Requests are serialized. Startup and response deadlines are each 20 seconds.
Late responses from an earlier request are ignored. Keep the bundle alive to
receive further requests. Do not send credentials, token values, or raw
upstream errors through diagnostic channels. MusicHub never sends Cookie,
SAPISID, Authorization or its local cache key to the bundle.

The contract does not implement token issuance; interoperability and token
validity depend on the supplied issuer and are not demonstrated by fake tests.
The experimental integration uses the supplied token for both the player and
media requests. Whether one token is accepted for both purposes, including
SABR, requires real testing. A generic media HTTP 403 can have other causes;
the existing stale URL refresh remains bounded independently.
