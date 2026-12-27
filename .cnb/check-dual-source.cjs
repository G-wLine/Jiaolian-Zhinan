const fs = require('node:fs');
const path = require('node:path');
const { createHash } = require('node:crypto');
const { spawnSync } = require('node:child_process');
const assert = require('node:assert/strict');

assert.equal(process.argv.length, 3, 'Usage: node .cnb/check-dual-source.cjs <extracted-source-package>');
const root = fs.realpathSync(process.argv[2]);
function safeFile(rel) {
  const p = fs.realpathSync(path.resolve(root, rel));
  assert.ok(!path.relative(root, p).startsWith('..') && !path.isAbsolute(path.relative(root, p)), rel);
  return p;
}
const read = rel => fs.readFileSync(safeFile(rel), 'utf8');
const hashes = read('SHA256SUMS.txt').replace(/^\uFEFF/, '').trim().split(/\r?\n/);
const checked = new Set();
for (const line of hashes) {
  const match = /^([a-f0-9]{64})  (.+)$/.exec(line);
  assert.ok(match, 'Invalid manifest line');
  const [, hash, rel] = match;
  assert.ok(!checked.has(rel), 'Duplicate manifest file: ' + rel);
  assert.equal(createHash('sha256').update(fs.readFileSync(safeFile(rel))).digest('hex'), hash, rel);
  checked.add(rel);
}
const gradle = read('jiaolian-android/app/build.gradle');
const code = gradle.match(/^\s*versionCode\s+(\d+)/m)?.[1];
assert.ok(code, 'Missing Android versionCode');
assert.equal(read('jiaolian-android/RELEASE_NOTES_CURRENT.md').match(/^versionCode:\s*(\d+)/m)?.[1], code);
const testDir = safeFile('wechat-tests');
const tests = fs.readdirSync(testDir).filter(f => f.endsWith('-test.cjs')).sort();
for (const required of ['trip-test.cjs', 'trip-place-test.cjs', '1a-exit-sort-test.cjs', 'iin-status-test.cjs', 'reader-test.cjs', 'trip-export-test.cjs']) {
  assert.ok(tests.includes(required), 'Missing regression: ' + required);
}
for (const name of tests) {
  assert.ok(checked.has('wechat-tests/' + name), 'Unlisted test: ' + name);
  const result = spawnSync(process.execPath, [safeFile('wechat-tests/' + name)], { cwd: root, stdio: 'inherit' });
  assert.equal(result.status, 0, name + ': ' + (result.error || result.signal || result.status));
}
console.log('PASS Android ' + code + ', ' + checked.size + ' hashes, ' + tests.length + ' packaged WeChat regressions');
