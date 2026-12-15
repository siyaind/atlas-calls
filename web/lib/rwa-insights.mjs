import {checked} from './data.mjs'
import {randomUUID} from 'node:crypto'

const DAY=86400000
const valid=x=>Number.isFinite(x)&&x>0
const optional=p=>p.catch(()=>null)

export function init(db){
 db.exec('CREATE TABLE IF NOT EXISTS rwa_rules(device TEXT,rwa TEXT,token TEXT,threshold REAL,inside INTEGER,revision TEXT,PRIMARY KEY(device,rwa,token))')
}
export function nominalGap(price,ref){
 return valid(price)&&valid(ref?.priceUsd)?(price/ref.priceUsd-1)*100:null
}
export function currentRules({db,device},rwa){
 return db.prepare('SELECT token,threshold FROM rwa_rules WHERE device=? AND rwa=?').all(device,rwa)
}
function usableQuote(ref,item,now=Date.now()){
 const at=Date.parse(item?.updated)
 const fresh=t=>Number.isFinite(t)&&now-t<1200000&&t<=now+60000
 return ref&&!ref.stale&&(ref.unit!=='share'||ref.session==='Regular session')&&
   fresh(ref.at)&&fresh(at)&&Math.abs(at-ref.at)<=1200000&&Number.isFinite(item?.gap)
}
export async function setRule(ctx,compare){
 const {db,device,body,fail}=ctx
 const id=checked(body.id),token=body.token===''?'':checked(body.token)
 if(body.enabled===false){
  db.prepare('DELETE FROM rwa_rules WHERE device=? AND rwa=? AND token=?').run(device,id,token)
  return {ok:true}
 }
 if(body.enabled!==true||!valid(body.threshold)||body.threshold>1000)fail(400,'Invalid threshold')
 const result=await compare({...ctx,q:{id},background:true})
 if(token&&!result.products.some(p=>p.asset.id===token))fail(400,'Issuer token unavailable')
 if(!result.ref)fail(422,'Reference unavailable')
 if(!usableQuote(result.ref,token?result.products.find(p=>p.asset.id===token):result))
   fail(422,'Gap alerts require recent prices during the reference market session')
 if(!currentRules(ctx,id).some(x=>x.token===token)&&db.prepare('SELECT COUNT(*) AS n FROM rwa_rules WHERE device=?').get(device).n>=12)fail(400,'12 active spread alerts')
 db.prepare('INSERT INTO rwa_rules VALUES(?,?,?,?,0,?) ON CONFLICT(device,rwa,token) DO UPDATE SET threshold=excluded.threshold,inside=0,revision=excluded.revision WHERE threshold<>excluded.threshold').run(device,id,token,body.threshold,randomUUID())
 return {ok:true}
}
export async function check(ctx,compare){
 const {db,device}=ctx
 const rules=db.prepare('SELECT * FROM rwa_rules WHERE device=?').all(device)
 const events=[]
 await Promise.all([...new Set(rules.map(x=>x.rwa))].map(async id=>{
  const data=await optional(compare({...ctx,q:{id},background:true}))
  const ref=data?.ref
  if(ref?.unit==='share'&&ref.session!=='Regular session')return
  for(const rule of rules.filter(x=>x.rwa===id)){
   const item=rule.token?data?.products?.find(p=>p.asset.id===rule.token):data
   if(!usableQuote(ref,item)){events.partial=true;continue}
   const triggered=Math.abs(item.gap)>=rule.threshold
   if(triggered===!!rule.inside)continue
   const result=db.prepare('UPDATE rwa_rules SET inside=? WHERE device=? AND revision=? AND inside=?').run(+triggered,device,rule.revision,rule.inside)
   if(result.changes&&triggered)events.push({kind:'rwa',asset:data.asset,title:item.asset.symbol+' · '+(item.gap>0?'Premium':'Discount'),body:item.gap.toFixed(2)+'% vs 1 '+data.asset.symbol+' '+ref.unit+' · '+ref.source})
  }
 }))
 return events
}

export function corporate(events={},now=Date.now()){
 const actions=[]
 for(const [key,kind] of [['dividends','Dividend'],['splits','Split'],['capitalGains','Capital gain']]){
  for(const row of Object.values(events?.[key]||{})){
   const at=row.date*1000
   if(!Number.isFinite(at)||at<now-365*DAY||at>now)continue
   const date=new Date(at).toISOString().slice(0,10)
   if(key==='splits'){
    if(valid(row.numerator)&&valid(row.denominator))actions.push({date,kind,ratio:row.numerator+' for '+row.denominator})
   }else if(valid(row.amount))actions.push({date,kind,amount:row.amount})
  }
 }
 return actions.sort((a,b)=>b.date.localeCompare(a.date))
}

function daily(rows,now){
 const values=new Map()
 for(const [t,p] of rows||[]){
  if(!valid(t)||!valid(p)||t<now-90*DAY||Math.floor(t/DAY)>=Math.floor(now/DAY))continue
  const day=Math.floor(t/DAY)
  if((values.get(day)?.t||0)<t)values.set(day,{p,t})
 }
 return values
}
export function correlation(a,b,now=Date.now()){
 const x=daily(a,now),y=daily(b,now)
 const days=[...x.keys()].filter(d=>y.has(d)).sort((a,b)=>a-b)
 const pairs=[]
 for(let i=1;i<days.length;i++){
  const d=days[i],prior=days[i-1]
  if(d-prior>4)continue
  pairs.push([Math.log(x.get(d).p/x.get(prior).p),Math.log(y.get(d).p/y.get(prior).p)])
 }
 if(pairs.length<15)return null
 const mean=k=>pairs.reduce((s,p)=>s+p[k],0)/pairs.length
 const m=mean(0),n=mean(1)
 let xy=0,xx=0,yy=0
 for(const [a,b] of pairs){xy+=(a-m)*(b-n);xx+=(a-m)**2;yy+=(b-n)**2}
 if(!(xx*yy>1e-32))return null
 return {r:Math.max(-1,Math.min(1,xy/Math.sqrt(xx*yy))),count:pairs.length}
}
export async function insights({q,cg,fail},read,exchangeQuote){
 const id=checked(q.id)
 const r=await cg('/rwas/'+id,{tokens:true,tokenized_market_data:true,perps_market_data:true},60)
 if(r.id!==id)fail(422,'Asset mismatch')
 const symbol=r.symbol.toUpperCase().replace('.','-')
 const equity=['stock','etf'].includes(r.asset_type)&&/^[A-Z]{1,6}(-[AB])?$/.test(symbol)
 const [aggregate,btc,sol,data]=await Promise.all([
  optional(cg('/rwas/'+id+'/market_chart',{days:90},3600)),
  ...['bitcoin','solana'].map(coin=>optional(cg('/coins/'+coin+'/market_chart',{days:90,vs_currency:'usd'},3600))),
  equity?optional(read('https://query1.finance.yahoo.com/v8/finance/chart/'+symbol+'?interval=1d&range=1y&events=div%2Csplits%2CcapitalGains',{},3600)):null
 ])
 const chart=data?.chart?.result?.[0]
 const verified=equity&&!!exchangeQuote(r,chart?.meta)
 const closes=verified?chart.timestamp?.map((time,i)=>[time*1000,chart.indicators?.quote?.[0]?.close?.[i]]):[]
 const actions=verified?corporate(chart.events):null
 const correlations=[['BTC',btc?.prices],['SOL',sol?.prices],[symbol+' share',closes]].flatMap(([name,rows])=>{
   const value=correlation(aggregate?.tokenized_prices,rows)
   return value?[{name,...value}]:[]
 })
 return {correlations,actions,dividends:actions?.filter(x=>x.kind==='Dividend').reduce((s,a)=>s+a.amount,0)}
}
