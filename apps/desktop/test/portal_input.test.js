'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');
const { spawnSync } = require('node:child_process');

test('Wayland portal key and wheel events', { skip: process.platform !== 'linux' }, () => {
  const result = spawnSync('python3', [path.join(__dirname, 'portal_input_test.py')], { encoding: 'utf8' });
  assert.equal(result.status, 0, result.error?.message || result.stderr || result.stdout);
});
