import WebSocket from 'ws'
import {checked} from './data.mjs'

const streams=new Map()
const channelFor=type=>type==='coin'?'CGSimplePrice':'OnchainSimpleTokenPrice'
const topic=a=>a.type==='coin'?a.id:a.network+':'+a.address

export function tick(a,x){
  if(a.type==='coin' ? x.c!=='C1'||x.i!==a.id||x.vs!=='usd' :
    x.c!=='G1'||x.n!==a.network||x.ta!==a.address)return
  if(!Number.isFinite(x.p)||x.p<=0||!Number.isFinite(x.t))return
  return {price:x.p,at:Math.round(x.t*1000),change:Number.isFinite(x.pp)?x.pp:null,stream:true}
}
function watch(a,key){
 const id=topic(a)
 const identifier=JSON.stringify({channel:channelFor(a.type)})
 const ws=new WebSocket('wss://stream.coingecko.com/v1',{headers:{'x-cg-pro-api-key':key},handshakeTimeout:7000,maxPayload:65536})
 const channel={listeners:new Set(),last:null,expires:Date.now()+25000}
 const cacheKey=a.type+":"+id
 streams.set(cacheKey,channel)
 let subscribed=false
 const command=(command,data)=>ws.send(JSON.stringify({command,identifier,data}))
 ws.on('open',()=>command('subscribe'))
 ws.on('message',data=>{
   try{
    const x=JSON.parse(data.toString())
    if(x.type==='confirm_subscription'&&!subscribed){
      subscribed=true
      const symbols=a.type==='coin'?{coin_id:[id],vs_currencies:['usd']}:{'network_id:token_addresses':[id]}
      command('message',JSON.stringify({...symbols,action:'set_tokens'}))
    }
    if(x.type==='reject_subscription'||x.code>=4000)ws.terminate()
    const price=tick(a,x)
    if(!price||price.at<(channel.last?.at||0))return
    channel.last=price
    for(const resolve of channel.listeners)resolve(price)
   }catch{}
 })
 const idle=setInterval(()=>{if(channel.expires<=Date.now())ws.terminate()},5000)
 ws.on('error',()=>ws.terminate())
 ws.on('close',()=>{
   clearInterval(idle)
   streams.delete(cacheKey)
   for(const resolve of channel.listeners)resolve(null)
 })
 return channel
}
export async function handle(ctx){
 if(ctx.path!=='/ticks'||ctx.method!=='GET')return
 const {q,price}=ctx
 const a=q.type==='token'?{type:q.type,network:checked(q.network),address:checked(q.address)}:{type:q.type,id:checked(q.id)}
 if(!['coin','rwa','token'].includes(q.type))ctx.fail(400,'Unknown market')
 const key=process.env.COINGECKO_API_KEY
 if(key && process.env.COINGECKO_PLAN!=='demo' && a.type!=='rwa' && (streams.has(a.type+':'+topic(a))||streams.size<4)){
   const c=streams.get(a.type+':'+topic(a))||watch(a,key)
   c.expires=Date.now()+26000
   if(c.last && c.last.at>Number(q.after||0)&&Date.now()-c.last.at<60000)return c.last
   const result=await new Promise(resolve=>{
     const done=x=>{clearTimeout(timer);c.listeners.delete(done);resolve(x)}
     const timer=setTimeout(()=>done(null),16000)
     c.listeners.add(done)
   })
   if(result&&Date.now()-result.at<60000)return result
 }
 const quote=await price(a)
 return {price:quote.usd,at:quote.at,stream:false}
}
