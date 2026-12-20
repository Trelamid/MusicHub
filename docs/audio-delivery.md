# Audio delivery

AudioSourceRouter selects the extractor and account mode. AudioStream describes the
representation. AudioDeliveryRouter dispatches playback and saving by delivery kind.

DIRECT_HTTP preserves the shared Media3 cache and parallel HTTP Range transfers.
SABR is an experimental, fixed-format ordinary-VOD transport using the endpoint
and configuration returned by the same accepted WEB player response. It uses
sequential UMP requests and validates complete response batches before exposing
bytes. Playback stores at most two temporary buffers, with a 128 MiB limit per
representation. Seeking within downloaded bytes is immediate; seeking forward
requires sequential buffering. Offline saving validates continuity and known size
before publication. SABR playback buffers are separate from the direct HTTP cache.

No automatic client switching, token acquisition, challenge recovery, redirects or
session renewal is implemented by this transport. Explicit protection requirements
and refused delivery are terminal. Diagnostic events contain only bounded categories
and numeric counters, and are gated by extended logging. Signed endpoints and opaque
configuration are never exported.

Wire-format field reference: NewTube's SABR protocol schemas and UMP framing
(https://github.com/aleixrodriala/newtube/tree/main/sabr-media3);
the implementation in this repository is a small independent Kotlin subset.
The upstream schema provenance is recorded in its PROVENANCE.md.
No new third-party runtime dependency or compiler/SDK upgrade is required.

Unit fixtures exercise multi-response continuity, size checks and terminal protection.
Real-device acceptance must cover playback, seeking, saving, cancellation, refusal,
and a direct-HTTP regression. The fixture tests do not establish server compatibility.
