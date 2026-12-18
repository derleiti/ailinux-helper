'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');
const version = require('../package.json').version;
const { bundledAsset, installBundledWeb } = require('../bundled_web');
const origin = 'https://api.ailinux.me';
test('bundled control UI is pinned to installed version; API and foreign origins pass through', async () => {
  let handler, installations = 0, forwarded = [];
  const ses = {
    protocol: { handle(scheme, fn) { assert.equal(scheme,'https'); handler=fn; installations++; } },
    fetch: async (req, init) => { forwarded.push([req.url,req.method,init]); return new Response('api'); },
  };
  const options = {origin,root:path.join(__dirname,'../../web'),version};
  installBundledWeb(ses,options); installBundledWeb(ses,options);
  assert.equal(installations,1);
  const html = await handler(new Request(origin+'/v1/mcp?app=old'));
  assert.equal(html.headers.get('x-ailinux-bundled-ui'),version);
  assert.match(await html.text(),/nativeVisionSelect/);
  const script = await handler(new Request(origin+'/v1/mcp/web/app.js?v=old'));
  assert.equal((await script.text()).match(/^const EXECUTOR_VERSION='([^']+)'/m)?.[1], version+'-browser');
  for(const [url,method] of [[origin+'/v1/mcp','POST'],[origin+'/v1/mcp/helper/android','GET'],[origin+'/v1/mcp/workspace/resume-ticket','POST'],['https://example.invalid/v1/mcp','GET'],[origin+'/v1/mcp/web/../../secret','GET']]) {
    const req = new Request(url,{method});
    assert.equal(bundledAsset(req,origin),null);
    assert.equal(await (await handler(req)).text(),'api');
  }
  assert.equal(forwarded.length,5);
  assert.ok(forwarded.every(([, , options])=>options.bypassCustomProtocolHandlers===true));
});

test('package workflows cannot mutate release assets or rebuild on stable tag', () => {
  const fs=require('node:fs');
  for(const name of ['build.yml','platform-artifacts.yml','platform-package-contract.yml']) {
    const source=fs.readFileSync(path.join(__dirname,'../../../.github/workflows',name),'utf8');
    assert.match(source,/workflow_dispatch:/);
    assert.doesNotMatch(source,/^\s+push:\s*$/m);
    assert.doesNotMatch(source,/gh release (?:create|upload|edit|delete)/);
  }
});
