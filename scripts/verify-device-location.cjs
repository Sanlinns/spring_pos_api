const fs=require('fs'), vm=require('vm'), assert=require('assert/strict');
const roots=process.argv.slice(2);
if (!roots.length) throw new Error('Pass the Next.js project directories to verify.');
const ts=require(roots[0]+'/node_modules/typescript');
function load(root,file,globals={}) {
 const source=fs.readFileSync(root+'/'+file,'utf8').replace('import "server-only";','');
 const code=ts.transpileModule(source,{compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2020}}).outputText;
 const exports={}; const sandbox={exports,require,console,Promise,Set,Number,Math,Headers,Response,setTimeout,clearTimeout,...globals};
 vm.runInNewContext(code,sandbox,{filename:file});return {exports,sandbox};
}
(async()=>{
 let checks=0;
 for(const root of roots) {
  let {exports:geo,sandbox}=load(root,'lib/device-location.ts');
  assert.equal(await geo.getDeviceLocation(),null);checks++;
  sandbox.navigator={geolocation:{getCurrentPosition(ok,fail,options){ assert.equal(options.enableHighAccuracy,true);assert.equal(options.maximumAge,300000);assert.equal(options.timeout,9000);ok({coords:{latitude:35,longitude:139,accuracy:18}}); }}};
  const location=await geo.getDeviceLocation();assert.equal(location.latitude,35);assert.equal(location.accuracy,18);checks++;
  sandbox.navigator.geolocation.getCurrentPosition=(_,fail)=>fail({code:1});assert.equal(await geo.getDeviceLocation(),null);checks++;
  sandbox.navigator.geolocation.getCurrentPosition=()=>{throw Error('unavailable');};assert.equal(await geo.getDeviceLocation(),null);checks++;
  sandbox.navigator.geolocation.getCurrentPosition=ok=>ok({coords:{latitude:Infinity,longitude:1,accuracy:0}});assert.equal(await geo.getDeviceLocation(),null);checks++;
  sandbox.navigator.geolocation.getCurrentPosition=()=>{};sandbox.setTimeout=(fn)=>setTimeout(fn,1);assert.equal(await geo.getDeviceLocation(),null);checks++;
  const {exports:display}=load(root,'lib/device-location-display.ts');
  assert.equal(display.formatDeviceLocation({district:'Shinjuku',city:'Tokyo',region:'tokyo',country:'Japan'}),'Shinjuku, Tokyo, Japan');checks++;
  assert.equal(display.deviceLocationDetail({locationSource:'GPS',locationAccuracy:25}),'GPS • ±25 m');checks++;
  assert.equal(display.deviceLocationDetail({locationSource:'IP'}),'Approximate network location');checks++;
  assert.equal(display.formatDeviceLocation({locationSource:'NONE'}),'Location unavailable');checks++;
  const {exports:bridge}=load(root,'lib/session-cookie-bridge.ts');
  const handler=bridge.withRefreshCookieBridge(async request=>{
    const response=new Response('{}',{headers:{'Set-Cookie':`pos_refresh=${request.headers.get('x-test')}; Path=/api/auth; HttpOnly; Secure; SameSite=Lax`}});
    await new Promise(resolve=>setTimeout(resolve,1));bridge.captureRefreshCookie(response);
    return new Response('{"token":"access-only"}');
  });
  const results=await Promise.all(['one','two'].map(value=>handler({headers:new Headers({'x-test':value})},{})));
  assert.equal(results[0].headers.getSetCookie().length,1);assert.match(results[0].headers.getSetCookie()[0],/pos_refresh=one;/);
  assert.match(results[1].headers.getSetCookie()[0],/pos_refresh=two;/);
  assert.equal(await results[0].text(),'{"token":"access-only"}');checks++;
  const proxySource=fs.readFileSync(root+'/lib/device-session-login.ts','utf8');
  assert.equal(proxySource.slice(proxySource.indexOf('export async function refreshDeviceSession')).includes('getDeviceLocation('),false);checks++;
 }
 console.log(`Frontend behavior checks passed: ${checks} (both projects).`);
})().catch(error=>{console.error(error);process.exitCode=1;});
