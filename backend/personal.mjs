import {handle as everyday} from './everyday.mjs'
import {refreshCalls} from './calls.mjs'

export function briefRows(p, watch, calls){
 const watched=[...(watch?.items||[])].sort((a,b)=>Math.abs(b.change24h||0)-Math.abs(a.change24h||0))
 const active=calls.filter(c=>c.status==='pending').sort((a,b)=>a.dueAt-b.dueAt)
 const completed=calls.filter(c=>c.status==='resolved').sort((a,b)=>b.dueAt-a.dueAt)
 const latest=completed[0]
 return {
   portfolio:p && (p.positions.length || p.warning || p.change) ? {
     totalUsd:p.totalUsd,partial:!!p.warning||p.unpriced>0,change:p.change
   }:null,
   watched:watched.slice(0,3),
   calls:calls.length?{active:active.length,next:active[0]?.dueAt,
     unavailable:calls.filter(c=>c.status==='unavailable').length,
     latest:latest&&{id:latest.id,hours:latest.hours??1,correct:latest.correct??null,symbol:latest.asset.symbol,benchmark:latest.benchmark,
       decision:latest.decision,edgePct:latest.edgePct,at:latest.dueAt}}:null
 }
}

async function dashboard(ctx){
 const parts=await Promise.allSettled([
  everyday({...ctx,path:'/portfolio',q:{}}),
  everyday({...ctx,path:'/watchlist',q:{}}),
  ctx.wallet?refreshCalls(ctx,ctx.wallet):[]
 ])
 const [p,w,c]=parts.map(r=>r.value)
 return {...briefRows(p,w,c||[]),partial:parts.some(r=>r.status==='rejected')}
}

function returns(values) {
 const a=(values||[]).slice(-169)
 if(a.length<48 || a.some(p=>!(p>0)))return []
 return a.slice(1).map((p,i)=>Math.log(p/a[i]))
}
export function related(a,b){
 const x=returns(a), y=returns(b)
 if(!x.length || x.length!==y.length)return null
 const avg=z=>z.reduce((s,v)=>s+v,0)/z.length
 const u=avg(x),v=avg(y)
 let sum=0,xx=0,yy=0
 for(let i=0;i<x.length;i++){
   sum+=(x[i]-u)*(y[i]-v)
   xx+=(x[i]-u)**2
   yy+=(y[i]-v)**2
 }
 return xx*yy>0?sum/Math.sqrt(xx*yy):null
}

export async function handle(ctx){
 if(ctx.method==='GET'&&ctx.path==='/dashboard')return dashboard(ctx)
 if(ctx.method!=='GET'||ctx.path!=='/personal')return
 const {db,device,cg}=ctx
 const assets=db.prepare('SELECT asset FROM daily_assets WHERE device=? AND (watched=1 OR quantity IS NOT NULL) ORDER BY rowid DESC LIMIT 100').all(device).map(r=>JSON.parse(r.asset))
 const interests=new Set(assets.filter(a=>a.type!=='rwa').map(a=>a.id).filter(Boolean))
 const options={vs_currency:'usd',sparkline:true,per_page:100}
 const universe=await cg('/coins/markets',options,900)
 const saved=universe.filter(c=>interests.has(c.id))
 const extra=[...interests].filter(id=>!universe.some(c=>c.id===id)).slice(0,10)
 if(extra.length)saved.push(...await cg('/coins/markets',{...options,ids:extra.join(',')},900).catch(()=>[]))
 const results=universe.filter(c=>!interests.has(c.id)).map(c=>{
   let match=null,score=0
   for(const s of saved.slice(0,12)){
     const r=related(c.sparkline_in_7d?.price,s.sparkline_in_7d?.price)
     if(r>score){match=s;score=r}
   }
   return {asset:{id:c.id,name:c.name,symbol:c.symbol.toUpperCase(),image:c.image,type:'coin'},priceUsd:c.current_price,change24h:c.price_change_percentage_24h,score,reason:match?'7D · '+match.symbol.toUpperCase()+'  r '+score.toFixed(2):'Market movers'}
 })
 if(!saved.length){
    if(assets.some(a=>a.type==='rwa')){
      const r=await cg('/rwas/markets',{per_page:30},180).catch(()=>[])
      const picks=r.filter(x=>!assets.some(a=>a.type==='rwa'&&a.id===x.id)).slice(0,12).map(x=>({asset:{id:x.id,symbol:x.symbol,name:x.name,type:'rwa',image:x.image},priceUsd:x.tokenized_market_data?.current_price,change24h:x.tokenized_market_data?.price_change_percentage_24h,reason:'RWA discovery'}))
      if(picks.length)return {items:picks}
    }
    return everyday({...ctx,path:'/markets',q:{view:'trending'}})
 }
 return {items:results.sort((a,b)=>b.score-a.score).slice(0,20)}
}
