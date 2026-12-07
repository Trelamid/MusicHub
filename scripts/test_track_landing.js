'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const root = path.resolve(__dirname, '..');
const source = fs.readFileSync(path.join(root, 'web/track/link.js'), 'utf8');
const id = 'aBcdE_f-123';
function render(search) {
    const elements = { open: { hidden: true }, youtube: { hidden: true }, status: {} };
    vm.runInNewContext(source, { URLSearchParams, window: { location: { search } },
        document: { getElementById: name => elements[name] } });
    return elements;
}
const result = render('?v=' + id);
assert.equal(result.open.href, 'musichub://track/' + id);
assert.equal(result.youtube.href, 'https://www.youtube.com/watch?v=' + id);
assert.equal(result.open.hidden, false);
assert.equal(result.youtube.hidden, false);
for (const search of ['', '?v=abc', '?v=' + id + '&v=' + id, '?v=https%3A%2F%2Fevil.org', '?v=%3Cscript%3E', '?v=' + id + '%2F', '?v=%61BcdE_f-123']) {
    const rejected = render(search);
    assert.equal(rejected.open.hidden, true, search);
    assert.equal(rejected.youtube.hidden, true, search);
    assert.equal(rejected.open.href, undefined, search);
    assert.equal(rejected.status.textContent, 'Некорректная ссылка на трек.');
}
const association = JSON.parse(fs.readFileSync(path.join(root, 'web/.well-known/assetlinks.json'), 'utf8'));
assert.equal(association[0].target.package_name, 'com.musichub');
assert.equal(association[0].relation[0], 'delegate_permission/common.handle_all_urls');
assert.match(association[0].target.sha256_cert_fingerprints[0], /^(?:[0-9A-F]{2}:){31}[0-9A-F]{2}$/);
const downloadRedirect = fs.readFileSync(path.join(root, 'web/_redirects'), 'utf8').trim();
assert.equal(downloadRedirect, '/MusicHub.apk https://github.com/Trelamid/MusicHub/releases/latest/download/MusicHub.apk 302');
for (const page of ['web/index.html', 'web/track/index.html']) {
    assert.match(fs.readFileSync(path.join(root, page), 'utf8'), /href="\/MusicHub\.apk"/);
}
console.log('PASS: landing-page, association and latest-release download checks');
