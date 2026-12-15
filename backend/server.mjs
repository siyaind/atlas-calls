import {settleDue,notices} from './tasks.mjs'
import * as inbox from './notifications.mjs'
import {thumbnail} from './images.mjs'
import {createServer} from 'node:http'
import {DatabaseSync} from 'node:sqlite'
import {createHash,randomBytes} from 'node:crypto'
import {existsSync,mkdirSync,readFileSync} from 'node:fs'
import {parseEnv} from 'node:util'
import {fileURLToPath} from 'node:url'
import {cg,price,ai,fail} from './data.mjs'

const dir=fileURLToPath(new URL('.',import.meta.url))
const env=dir+'.env'
if(existsSync(env))for (const [k,v] of Object.entries(parseEnv(readFileSync(env,'utf8'))))process.env[k]??=v
const modules=[await import('./installation.mjs')]
for(const name of ['research','calls','everyday','intelligence','rwa','community','finance','swap','stream','articles','orders','personal','discovery']){
  if(existsSync(dir+name+'.mjs'))modules.push(await import('./'+name+'.mjs'))
}
mkdirSync(dir+'local',{recursive:true})
const db=new DatabaseSync(process.env.ATLAS_DB||dir+'local/atlas.sqlite')
db.exec('PRAGMA journal_mode=WAL;PRAGMA foreign_keys=ON;CREATE TABLE IF NOT EXISTS sessions(hash TEXT PRIMARY KEY, device TEXT, wallet TEXT, expiry INTEGER)')
for(const mod of modules)await mod.init?.(db)
inbox.init(db)
const settle=()=>settleDue({db,cg,price,fail}).catch(()=>console.error('Settlement deferred'))
setInterval(settle,60000).unref()
setTimeout(settle,3000).unref()
const hash=s=>createHash('sha256').update(s).digest('hex')
async function handle(req){
 if(!['GET','POST'].includes(req.method)||req.headers.origin)fail(403,'Local app requests only')
 const url=new URL(req.url,'http://localhost')
 const path=url.pathname
 if(path==='/health')return {ok:true,build:2,release:'1.7.0',androidBuild:12,modules:modules.length,market:process.env.COINGECKO_API_KEY?'configured':'public'}
 if(path==='/notifications/dispatch'){
  if(req.method!=='GET'||!process.env.CRON_SECRET||req.headers.authorization!=='Bearer '+process.env.CRON_SECRET)fail(401,'Unauthorized')
  return inbox.dispatch({db,cg,price,ai,fail,method:'GET',body:{},q:{}},modules)
 }
 const device=req.headers['x-atlas-device']
 if(!/^[a-zA-Z0-9_-]{20,128}$/.test(device||''))fail(401,'Unknown device')
 const token=(req.headers.authorization||'').replace(/^Bearer /,'')
 const wallet=token?db.prepare('SELECT wallet FROM sessions WHERE hash=? AND device=? AND expiry>?').get(hash(token),device,Date.now())?.wallet:''
 if(token&&!wallet)fail(401,'Wallet session expired')
 if(path==='/auth/logout'&&req.method==='POST'){db.prepare('DELETE FROM sessions WHERE hash=? AND device=?').run(hash(token),device);return {ok:true}}
 const createSession=wallet=>{
   const id=randomBytes(32).toString('hex')
   db.prepare('DELETE FROM sessions WHERE expiry<=? OR device=?').run(Date.now(),device)
   db.prepare('INSERT INTO sessions VALUES(?,?,?,?)').run(hash(id),device,wallet,Date.now()+86400000)
   return id
 }
 const chunks=[];let bytes=0
 for await(const b of req){bytes+=b.length;if(bytes>192000)fail(413,'Too much data');chunks.push(b)}
 let body={}
 if(bytes)try{body=JSON.parse(Buffer.concat(chunks));if(!body||typeof body!=='object'||Array.isArray(body))throw Error()}catch{fail(400,'Invalid request')}
 const ctx={db,method:req.method,path,q:Object.fromEntries(url.searchParams),body,actor:wallet?'wallet:'+wallet:'device:'+device,device,wallet,token,createSession,cg,price,ai,fail}
 if(path.startsWith('/notifications/')){
  const result=await inbox.notifications(ctx,modules)
  if(result!==undefined)return result
 }
 if(path==="/notices" && req.method==="POST")return notices(ctx,modules)
 for(const mod of modules){
   const result=await mod.handle(ctx)
   if(result!==undefined)return result
 }
 fail(404,'Unavailable')
}
createServer(async(req,res)=>{
 res.setHeader('content-type','application/json; charset=utf-8');res.setHeader('cache-control','no-store')
 try{
   if(req.method==='GET'&&!req.headers.origin&&req.url.startsWith('/icon?')){
     const result=await thumbnail(new URL(req.url,'http://localhost').searchParams.get('url')).catch(()=>null)
     if(!result)fail(404,'Image unavailable')
     res.setHeader('Content-Type',result.mime)
     res.setHeader('X-Content-Type-Options','nosniff')
     res.setHeader('Cache-Control','private, max-age=86400')
     res.end(result.data)
     return
   }
   res.end(JSON.stringify(await handle(req)))
 }catch(e){
   res.statusCode=Number.isInteger(e.status)&&e.status>=400&&e.status<=599?e.status:500
   if(res.statusCode===500)console.error(req.method,req.url.split('?')[0],e.name,e.stack?.split('\n')[1])
   res.end(JSON.stringify({error:res.statusCode===500?'Service unavailable':e.message}))
 }
}).listen(Number(process.env.PORT||8787),'127.0.0.1',()=>console.log('Atlas local • '+modules.length+' modules • '+(process.env.PORT||8787)))
