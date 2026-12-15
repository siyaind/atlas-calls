import test from 'node:test'
import assert from 'node:assert/strict'
import {generateKeyPairSync,sign} from 'node:crypto'
import {readFileSync} from 'node:fs'
import {createScheduler} from './scheduler.mjs'

const {privateKey,publicKey}=generateKeyPairSync('rsa',{modulusLength:2048})
const key={...publicKey.export({format:'jwk'}),use:'sig',alg:'RS256',kid:'first'}
const base=1800000000
const path='/notifications/dispatch'
const claims={
 iss:'https://token.actions.githubusercontent.com',aud:'https://atlascalls.xyz/api/notifications/dispatch',
 sub:'repo:siyaind@326461179/atlas-calls@1495939278:ref:refs/heads/main',
 repository:'siyaind/atlas-calls',repository_id:'1495939278',repository_owner_id:'326461179',
 repository_visibility:'public',ref:'refs/heads/main',ref_type:'branch',
 workflow_ref:'siyaind/atlas-calls/.github/workflows/alerts.yml@refs/heads/main',
 event_name:'schedule',runner_environment:'github-hosted',jti:'test-token',
 nbf:base-600,iat:base,exp:base+300
}
function token(overrides={},header={}){
 const enc=obj=>Buffer.from(JSON.stringify(obj)).toString('base64url')
 const body=enc({typ:'JWT',alg:'RS256',kid:key.kid,...header})+'.'+enc({...claims,...overrides})
 return 'Bearer '+body+'.'+sign('RSA-SHA256',Buffer.from(body),privateKey).toString('base64url')
}
function make(){
 const state={now:base,requests:0,keys:[key]}
 state.auth=createScheduler(async (url,options)=>{
   state.requests++
   state.url=url
   state.redirect=options.redirect
   if(state.offline)throw Error('Unavailable')
   return Response.json({keys:state.keys})
 },()=>state.now*1000)
 return state
}
test('only the dedicated main-branch Actions identity authorizes the dispatch endpoint',async()=>{
 const s=make(),header=token()
 assert.equal(await s.auth('GET','/settle',header),false)
 assert.equal(await s.auth('GET','/notifications/check',header),false)
 assert.equal(await s.auth('POST',path,header),false)
 assert.equal(s.requests,0)
 const both=await Promise.all([s.auth('GET',path,header),s.auth('GET',path,header)])
 assert.deepEqual(both.sort(),[false,true])
 assert.equal(await s.auth('GET',path,token({jti:'manual',event_name:'workflow_dispatch',sub:'repo:siyaind/atlas-calls:ref:refs/heads/main'})),true)
 assert.equal(s.requests,1)
 assert.equal(s.url,'https://token.actions.githubusercontent.com/.well-known/jwks')
 assert.equal(s.redirect,'error')
})

test('existing cron authentication is explicit and does not grant permission on other routes',async()=>{
 const {auth}=make()
 for(const route of [path,'/settle']){
   assert.equal(await auth('GET',route,'Bearer test','test'),true)
   assert.equal(await auth('GET',route,'Bearer wrong','test'),false)
   assert.equal(await auth('GET',route,'Bearer undefined',undefined),false)
   assert.equal(await auth('GET',route,'Bearer ',''),false)
   assert.equal(await auth('POST',route,'Bearer test','test'),false)
 }
 assert.equal(await auth('GET','/swap/submit','Bearer test','test'),false)
})

test('signed but unrelated or stale claims and untrusted key parameters are rejected before network access',async()=>{
 const s=make()
 for(const change of [
    {iss:'https://example.invalid'},{aud:'https://atlascalls.xyz/api/settle'},{aud:[claims.aud]},
    {repository:'someone/atlas-calls'},{repository_id:'10'},{repository_owner_id:'1'},
    {repository_visibility:'private'},{runner_environment:'self-hosted'},{sub:'repo:someone/atlas-calls:pull_request'},
    {event_name:'push'},{event_name:'pull_request_target'},{ref:'refs/heads/fork'},{ref_type:'tag'},
    {workflow_ref:claims.workflow_ref.replace('alerts.yml','another.yml')},{job_workflow_ref:'foreign/workflow'},
    {nbf:base+90},{iat:base+90},{iat:base-121},{exp:base},{exp:base+601},{exp:String(base+30)},{jti:''}
 ])assert.equal(await s.auth('GET',path,token(change)),false,JSON.stringify(change))
 for(const bad of [{alg:'none'},{alg:'HS256'},{kid:''},{jku:'https://example.invalid'},{jwk:key},{crit:['b64']}]){
   assert.equal(await s.auth('GET',path,token({},bad)),false)
 }
 for(const bad of [undefined,'Bearer a.b.c','Bearer '+'a'.repeat(14000),token()+' extra'])assert.equal(await s.auth('GET',path,bad),false)
 assert.equal(s.requests,0)
})

test('signature and key validation fail closed on forgery, rotation and provider outages',async()=>{
 const s=make()
 const header=token()
 const sig=header.lastIndexOf('.')+1
 const bad=header.slice(0,sig)+(header[sig]==='a'?'b':'a')+header.slice(sig+1)
 assert.equal(await s.auth('GET',path,bad),false)
 const rotated=token({jti:'new'},{kid:'new'})
 assert.equal(await s.auth('GET',path,rotated),false)
 assert.equal(s.requests,1)
 s.now+=31
 s.keys=[{...key,kid:'new'}]
 assert.equal(await s.auth('GET',path,rotated),true)
 assert.equal(s.requests,2)
 s.now+=3601
 s.offline=true
 assert.equal(await s.auth('GET',path,token({iat:s.now,exp:s.now+300},{kid:'new'})),false)
 assert.equal(s.requests,3)
})

test('workflow is pinned, credential-free and has no checkout or third-party action',()=>{
 const source=readFileSync(new URL('../.github/workflows/alerts.yml',import.meta.url),'utf8')
 assert.ok(source.includes(claims.aud))
 assert.ok(source.includes(claims.repository_id))
 assert.match(source,/cron: '2-59\/5 \* \* \* \*'/)
 assert.match(source,/id-token: write/)
 assert.doesNotMatch(source,/uses:|secrets\.|checkout|pull_request|push:/)
})
