import {constants,createPublicKey,verify,timingSafeEqual} from 'node:crypto'

const issuer='https://token.actions.githubusercontent.com'
const audience='https://atlascalls.xyz/api/notifications/dispatch'
const repository='siyaind/atlas-calls'
const repositoryId='1495939278',ownerId='326461179'
const branch='refs/heads/main'
const workflow=repository+'/.github/workflows/alerts.yml@'+branch
const subjects=new Set([
  'repo:'+repository+':ref:'+branch,
  'repo:siyaind@'+ownerId+'/atlas-calls@'+repositoryId+':ref:'+branch
])

function validClaims(c,now){
  return c.iss===issuer&&c.aud===audience&&subjects.has(c.sub)&&
    c.repository===repository&&c.repository_id===repositoryId&&c.repository_owner_id===ownerId&&
    c.repository_visibility==='public'&&c.runner_environment==='github-hosted'&&
    c.ref===branch&&c.ref_type==='branch'&&c.workflow_ref===workflow&&
    (!Object.hasOwn(c,'job_workflow_ref')||c.job_workflow_ref===workflow)&&
    ['schedule','workflow_dispatch'].includes(c.event_name)&&
    typeof c.jti==='string'&&c.jti.length>0&&c.jti.length<=256&&
    [c.exp,c.iat,c.nbf].every(Number.isSafeInteger)&&c.nbf<=now+30&&c.nbf<c.exp&&
    c.iat<=now+30&&c.iat>=now-120&&c.exp>now&&c.exp>c.iat&&c.exp-c.iat<=600
}

function equalSecret(header,secret){
  if(!secret)return false
  const a=Buffer.from(header),b=Buffer.from('Bearer '+secret)
  return a.length===b.length&&timingSafeEqual(a,b)
}

// Pin the provider independently of any untrusted JOSE headers. Coalesce
// key fetches and limit refreshes on unknown IDs while allowing key rotation.
export function createScheduler(fetchKeys=fetch,clock=Date.now){
  let keys=new Map(),refresh,pulled=-Infinity,loaded=-Infinity
  const seen=new Map()
  async function keyFor(id){
    const now=clock()
    if(keys.has(id)&&now-loaded<3600000)return keys.get(id)
    if(!refresh&&now-pulled>=30000){
      pulled=now
      refresh=(async()=>{
        const result=await fetchKeys(issuer+'/.well-known/jwks',{redirect:'error',signal:AbortSignal.timeout(5000)})
        if(!result.ok)throw Error('Key service unavailable')
        const jwks=await result.json()
        const next=new Map()
        for(const jwk of jwks.keys){
          if(jwk.kty!=='RSA'||jwk.use!=='sig'||jwk.alg!=='RS256'||!jwk.kid)continue
          const key=createPublicKey({key:jwk,format:'jwk'})
          if(key.asymmetricKeyDetails?.modulusLength>=2048)next.set(jwk.kid,key)
        }
        if(!next.size)throw Error('No signing keys')
        keys=next
        loaded=clock()
      })().finally(()=>{refresh=undefined})
    }
    if(refresh)await refresh
    return clock()-loaded<3600000?keys.get(id):undefined
  }
  return async function authorize(method,path,header,secret){
    if(method!=='GET'||!['/settle','/notifications/dispatch'].includes(path)||typeof header!=='string'||header.length>12000)return false
    if(equalSecret(header,secret))return true
    if(path!=='/notifications/dispatch')return false
    const match=/^Bearer ([A-Za-z0-9_-]+)\.([A-Za-z0-9_-]+)\.([A-Za-z0-9_-]+)$/.exec(header)
    if(!match)return false
    try{
      const [,head,body,sig]=match
      const h=JSON.parse(Buffer.from(head,'base64url'))
      if(h.alg!=='RS256'||h.typ!=='JWT'||typeof h.kid!=='string'||!/^[A-Za-z0-9_-]{1,128}$/.test(h.kid)||
         ['jku','jwk','x5u','crit','b64'].some(k=>Object.hasOwn(h,k)))return false
      const claims=JSON.parse(Buffer.from(body,'base64url'))
      if(!validClaims(claims,Math.floor(clock()/1000)))return false
      const key=await keyFor(h.kid)
      if(!key||!verify('RSA-SHA256',Buffer.from(head+'.'+body),
        {key,padding:constants.RSA_PKCS1_PADDING},Buffer.from(sig,'base64url')))return false
      const now=Math.floor(clock()/1000)
      if(!validClaims(claims,now))return false
      for(const [id,exp] of seen)if(exp<=now)seen.delete(id)
      if(seen.has(claims.jti))return false
      seen.set(claims.jti,claims.exp)
      return true
    }catch{return false}
  }
}
export const authorizeScheduler=createScheduler()
