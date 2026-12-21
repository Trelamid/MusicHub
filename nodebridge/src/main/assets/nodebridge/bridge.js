// Preloaded into Node (--require) before the user script.
// Exposes global `bridge`: bridge.send(channel, obj), bridge.on(channel, cb), bridge.off(channel, cb).
// Messages cross the native boundary as JSON strings.
'use strict';

const native = process._linkedBinding('musichub_bridge');
const handlers = new Map();

function send(channel, obj) {
  if (typeof channel !== 'string' || channel.length === 0) {
    throw new TypeError('channel must be a non-empty string');
  }
  const json = JSON.stringify(obj === undefined ? null : obj);
  native.send(channel, json === undefined ? 'null' : json);
}

function on(channel, cb) {
  if (typeof cb !== 'function') throw new TypeError('callback must be a function');
  let list = handlers.get(channel);
  if (!list) handlers.set(channel, (list = []));
  list.push(cb);
}

function off(channel, cb) {
  const list = handlers.get(channel);
  if (!list) return;
  const i = list.indexOf(cb);
  if (i >= 0) list.splice(i, 1);
}

native.setReceiver((channel, json) => {
  let payload;
  try {
    payload = JSON.parse(json);
  } catch (e) {
    send('__error', { channel, message: 'invalid JSON: ' + e.message });
    return;
  }
  for (const cb of (handlers.get(channel) || []).slice()) {
    try {
      cb(payload);
    } catch (e) {
      send('__error', { channel, message: String(e && e.message || e) });
    }
  }
});

// Reserved: graceful shutdown requested by Kotlin. The ":node" process is recycled afterwards.
on('__stop', () => process.exit(0));

process.on('uncaughtException', (e) => {
  try { send('__error', { channel: null, message: String(e && e.stack || e) }); } catch (_) {}
});

global.bridge = Object.freeze({ send, on, off });
