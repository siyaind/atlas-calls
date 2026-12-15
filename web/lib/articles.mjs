import {semantic} from './semantic.mjs'
import {lookup} from 'node:dns/promises'
import {get} from 'node:https'
import ipaddr from 'ipaddr.js'
import {Parser} from 'htmlparser2'
import {fail} from './data.mjs'

export function publicIPv4(value){
 try{
   const ip=ipaddr.parse(value)
   return ip.kind()==='ipv4' && ip.range()==='unicast'
 }catch{return false}
}

export function articleText(html){
 const parts=[], article=[]
 let hidden=0,main=0
 const drop=new Set(['script','style','header','footer','nav','aside','noscript','template','svg','form','iframe','button'])
 const layout=new Set(['div','p','section','h1','h2','h3','br','li','title','article'])
 const add=s=>{parts.push(s);if(main)article.push(s)}
 const reader=new Parser({
   onopentag(name){
     if(drop.has(name))hidden++
     if(name==='article'||name==='main')main++
     if(layout.has(name))add('\n')
   },
   onclosetag(name){
     if(drop.has(name))hidden--
     if(name==='article'||name==='main')main--
     if(layout.has(name))add('\n')
   },
   ontext(s){if(!hidden)add(s)}
 })
 reader.end(html)
 const normalize=items=>items.join('').split('\n').map(s=>s.trim().replace(/\s+/g,' ')).filter(Boolean).join('\n')
 const content=normalize(article)
 return (content.length>200?content:normalize(parts)).slice(0,12000)
}

// Resolve once per hop, pin the public IPv4 address, and verify TLS for the original hostname.
export async function fetchArticle(value,remaining=3){
 let url
 try{url=new URL(value)}catch{fail(400,'Invalid link')}
 if(value.length>2048||url.protocol!=='https:'||url.username||url.password||url.port||!url.hostname.includes('.'))fail(400,'Public HTTPS links only')
 const host=await lookup(url.hostname,{family:4}).catch(()=>null)
 if(!publicIPv4(host?.address))fail(400,'Link unavailable')
 const res=await new Promise((resolve,reject)=>{
    get(url,{agent:false,family:4,lookup:(_host,_opts,cb)=>cb(null,host.address,4),headers:{Accept:'text/html,text/plain','User-Agent':'AtlasCalls/1.0'},signal:AbortSignal.timeout(8500)},resolve).on('error',reject)
 }).catch(()=>null)
 if(!res)fail(502,'Page unavailable')
 if([301,302,303,307,308].includes(res.statusCode)&&res.headers.location&&remaining>0){
    res.destroy()
    return fetchArticle(new URL(res.headers.location,url).href,remaining-1)
 }
 const mime=res.headers['content-type']?.split(';')[0].trim()
 if(res.statusCode!==200||!['text/html','text/plain'].includes(mime)){res.destroy();fail(422,'Page unavailable')}
 const data=[]
 let bytes=0
 for await(const chunk of res){
    bytes+=chunk.length
    if(bytes>2000000)fail(413,'Page too large')
    data.push(chunk)
 }
 const raw=Buffer.concat(data).toString('utf8')
 const text=mime==='text/html'?articleText(raw):raw.slice(0,12000)
 if(!text.trim())fail(422,'No readable text')
 return text
}

const stop=new Set('and the for from into with than what are was this that his her our will you how can have has but via not who its about when there why where does'.split(' '))
const tokens=s=>new Set((s.toLowerCase().match(/[\p{L}\p{N}]{2,}/gu)||[]).filter(w=>!stop.has(w)))
export function extract(text,question=''){
 const sentences=text.split(/(?<=[.!?])\s+|\n+/).map(s=>s.trim()).filter(s=>s.length>28).slice(0,80)
 if(!sentences.length)return text.trim().slice(0,360)
 const terms=sentences.map(tokens),query=tokens(question)
 const weights=terms.map((a,i)=>terms.map((b,j)=>{
   if(i===j||!a.size||!b.size)return 0
   let shared=0
   for(const w of a)if(b.has(w))shared++
   return shared/Math.sqrt(a.size*b.size)
 }))
 const sums=weights.map(r=>r.reduce((a,b)=>a+b,0)||1)
 let ranks=sentences.map(()=>1)
 for(let round=0;round<12;round++){
   ranks=weights.map(row=>.15+.85*row.reduce((v,w,i)=>v+w*ranks[i]/sums[i],0))
 }
 const scores=terms.map((words,i)=>({i,score:ranks[i]+[...query].filter(w=>words.has(w)).length*4}))
 const chosen=scores.sort((a,b)=>b.score-a.score).slice(0,3).sort((a,b)=>a.i-b.i)
 return [...new Set(chosen.map(({i})=>sentences[i]))].join(' ').slice(0,850)
}

export async function handle(ctx){
 if(ctx.method!=='POST')return
 if(ctx.path==='/article')return {text:await fetchArticle(String(ctx.body.url||''))}
 if(ctx.path!=='/brief')return
 const text=String(ctx.body.text||'').slice(0,12000)
 const question=String(ctx.body.question||'').trim().slice(0,300)
 if(!text.trim())fail(400,'No article text')
 const answer=ctx.body.generate===true?await ctx.ai('Summarize this article or answer the question in 100 words or fewer. Explain which assets appear and why, grounding each claim in the supplied article. State if information is missing. No trade recommendations. Plain text.',{article:text,question}).catch(()=>null):null
 if(answer)return {mode:'AI brief',answer}
 const lines=text.split(/(?<=[.!?])\s+|\n+/).map(s=>s.trim()).filter(s=>s.length>28)
 if(lines.length>=2){
    const ranked=await semantic(question,lines).catch(()=>null)
    if(ranked)return {mode:'Local AI · key passages',answer:ranked.slice(0,900)}
 }
 return {mode:'Key passages',answer:extract(text,question)}
}
