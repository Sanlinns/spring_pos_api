const http=require('http'),{spawn}=require('child_process'),assert=require('assert/strict'),crypto=require('crypto');
const roots=process.argv.slice(2);if(!roots.length)throw Error('Pass frontend directories');
let loginBody,refreshCalls=0;
const tokenPart=value=>Buffer.from(JSON.stringify(value)).toString('base64url');
const payload={sub:'1',accountId:1,type:'USER',role:'ADMIN',shopId:10,shopCode:'SHOP',businessType:'SUPERMARKET',sid:'00000000-0000-0000-0000-000000000001',exp:Math.floor(Date.now()/1000)+900};
const unsigned=tokenPart({alg:'HS256',typ:'JWT'})+'.'+tokenPart(payload);
const token=unsigned+'.'+crypto.createHmac('sha256','test-only').update(unsigned).digest('base64url');
const mock=http.createServer(async(req,res)=>{
 let body='';for await(const chunk of req)body+=chunk;
 if(req.url==='/api/auth/login') {loginBody=JSON.parse(body);assert.equal(req.headers['x-device-id'],'installation-test0001');}
 else if(req.url==='/api/auth/refresh'){refreshCalls++;assert.equal(req.headers.cookie,'pos_refresh=test-only-refresh');}
 else if(req.url==='/api/auth/staff/login'){loginBody=JSON.parse(body);}
 else{res.writeHead(404).end();return;}
 res.setHeader('Content-Type','application/json');res.setHeader('Set-Cookie','pos_refresh=test-only-refresh; Path=/api/auth; Max-Age=64800; HttpOnly; SameSite=Lax');
 res.end(JSON.stringify({token,username:'owner',role:'ADMIN',shopId:10,shopCode:'SHOP',businessType:'SUPERMARKET',shopStatus:'ACTIVE',subscriptionPlan:'TRIAL',features:{},limits:{}}));
});
(async()=>{
 await new Promise(resolve=>mock.listen(18081,'127.0.0.1',resolve));
 try {for(let i=0;i<roots.length;i++) {
  const root=roots[i],port=18031+i,origin=`http://localhost:${port}`;
  const proc=spawn(process.execPath,[root+'/node_modules/next/dist/bin/next','start','-p',String(port)],{cwd:root,windowsHide:true,stdio:'ignore',env:{...process.env,NEXTAUTH_URL:origin,NEXTAUTH_SECRET:'test-only-nextauth-secret-32-characters',APP_FRONTEND_ORIGIN:origin,REMOTE_API_BASE_URL:'http://127.0.0.1:18081',NEXT_PUBLIC_API_BASE_URL:'http://127.0.0.1:18081'}});
  try{
   let csrf;for(let n=0;n<80;n++){try{const r=await fetch(origin+'/api/auth/csrf');if(r.ok){csrf=r;break;}}catch{}await new Promise(resolve=>setTimeout(resolve,250));}
   assert.ok(csrf,'Next server started');const cookies=csrf.headers.getSetCookie().map(c=>c.split(';')[0]).join('; ');const {csrfToken}=await csrf.json();
   const fields=new URLSearchParams({username:'owner',password:'Password123!',shopCode:'SHOP',deviceId:'installation-test0001',deviceName:'GPS Test',latitude:'35.69',longitude:'139.7',locationAccuracy:'18',csrfToken,callbackUrl:origin+'/dashboard',json:'true'});
   const login=await fetch(origin+'/api/auth/callback/credentials',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded',Cookie:cookies,Origin:origin},body:fields,redirect:'manual'});
   assert.ok(login.headers.getSetCookie().some(c=>c.startsWith('pos_refresh=')&&/HttpOnly/i.test(c)),'HttpOnly backend cookie propagated to browser');
   assert.equal(loginBody.latitude,35.69);assert.equal(loginBody.longitude,139.7);assert.equal(loginBody.locationAccuracy,18);
   assert.equal((await login.text()).includes('test-only-refresh'),false,'no refresh value in JSON');
   const refresh=await fetch(origin+'/api/auth/refresh',{method:'POST',headers:{Origin:origin,Cookie:'pos_refresh=test-only-refresh'}});
   assert.equal(refresh.status,200);assert.equal((await refresh.json()).token,token);
   const denied=await fetch(origin+'/api/auth/refresh',{method:'POST',headers:{Origin:'https://evil.example',Cookie:'pos_refresh=test-only-refresh'}});
   assert.equal(denied.status,403);
   const staff=await fetch(origin+'/api/auth/staff-login',{method:'POST',headers:{Origin:origin,'Content-Type':'application/json','X-Device-ID':'installation-test0001','X-Device-Name':'GPS Test'},body:JSON.stringify({staffId:900,password:'Password123!',shopCode:'SHOP',latitude:35.69,longitude:139.7,locationAccuracy:18})});
   assert.equal(staff.status,200);assert.equal(loginBody.staffId,900);assert.ok(staff.headers.getSetCookie().some(c=>/HttpOnly/i.test(c)));
   console.log(`Next.js auth bridge integration passed: ${root}`);
  }finally{proc.kill();await new Promise(resolve=>{if(proc.exitCode!==null)resolve();else proc.once('exit',resolve);});}
 }}finally{mock.close();}
 assert.equal(refreshCalls,roots.length);
})().catch(error=>{console.error(error.message);process.exitCode=1;mock.close();});
