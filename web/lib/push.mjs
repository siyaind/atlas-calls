import {sign} from 'node:crypto'
const oauth='https://oauth2.googleapis.com/token'
let cached
function account(){
 try{return JSON.parse(process.env.FIREBASE_SERVICE_ACCOUNT_JSON||'{}')}catch{return {}}
}
export function pushConfig(){
 const {project_id:projectId,private_key,client_email}=account()||{}
 const {FIREBASE_ANDROID_APP_ID:appId,FIREBASE_ANDROID_API_KEY:apiKey}=process.env
 const senderId=appId?.match(/^1:(\d+):android:[a-f0-9]+$/i)?.[1]
 if(!senderId||!apiKey||!private_key||!client_email||!projectId)return {enabled:false}
 return {enabled:true,appId,apiKey,senderId,projectId}
}
const encode=x=>Buffer.from(JSON.stringify(x)).toString('base64url')
async function access(a){
 const now=Math.floor(Date.now()/1000)
 if(cached?.email===a.client_email&&cached.exp>now+90)return cached.token
 const payload=encode({alg:'RS256',typ:'JWT'})+'.'+encode({
   iss:a.client_email,scope:'https://www.googleapis.com/auth/firebase.messaging',aud:oauth,iat:now,exp:now+3600
 })
 const assertion=payload+'.'+sign('RSA-SHA256',Buffer.from(payload),a.private_key).toString('base64url')
 const res=await fetch(oauth,{method:'POST',signal:AbortSignal.timeout(6000),
  body:new URLSearchParams({grant_type:'urn:ietf:params:oauth:grant-type:jwt-bearer',assertion})})
 if(!res.ok)throw Error('Push authentication failed')
 const d=await res.json()
 if(!d.access_token)throw Error('Missing authorization')
 cached={email:a.client_email,exp:now+d.expires_in,token:d.access_token}
 return cached.token
}
export async function wakePhone(token){
 if(!pushConfig().enabled)return 'disabled'
 const a=account()
 const key=await access(a)
 const res=await fetch('https://fcm.googleapis.com/v1/projects/'+encodeURIComponent(a.project_id)+'/messages:send',{
  method:'POST',signal:AbortSignal.timeout(7000),
  headers:{authorization:'Bearer '+key,'content-type':'application/json'},
  body:JSON.stringify({message:{token,data:{type:'atlas.sync'},android:{priority:'NORMAL',ttl:'1800s',collapse_key:'atlas.sync'}}})
 })
 if(res.ok)return 'ok'
 if(res.status===404&&(await res.json()).error?.details?.some(d=>d.errorCode==='UNREGISTERED'))return 'gone'
 return 'retry'
}
