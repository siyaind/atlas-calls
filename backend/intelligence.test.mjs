import { test } from 'node:test'
import assert from 'node:assert/strict'
import { DatabaseSync } from 'node:sqlite'
import { handle, init } from './intelligence.mjs'
import { fail } from './data.mjs'

const asset={type:'coin',id:'solana'}
const contract={market:'Demo',symbol:'SOLUSD',coin_id:'solana',contract_type:'perpetual',open_interest:99,funding_rate:0.01}
const unavailable=async()=>{throw new Error('offline')}
function setup(overrides={}) {
 const db = new DatabaseSync(':memory:')
 init(db)
 return (path,body={},device='device-a')=>handle({db,device,path:'/intelligence/'+path,method:'POST',body:{asset,...body},fail,cg:unavailable,price:unavailable,ai:unavailable,...overrides})
}
test('Contract fallback scopes symbols to exact coin, excludes futures and unknown rates',async()=>{
 const run=setup({cg:async path=>path==='/derivatives'?[
   contract,{...contract,market:'B',open_interest:null,funding_rate:null},{...contract,coin_id:'other'},
   {...contract,contract_type:'futures'}
 ]:unavailable()})
 const r=await run('perps')
 assert.equal(r.interest,99)
 assert.equal(r.volume,null)
 assert.equal(r.reported,1)
 assert.equal(r.count,2)
 assert.equal(r.history.length,0)
})
test('RWA funding and aggregate OI use the requested underlying, never blended venue totals',async()=>{
 const run=setup({cg:async (p,q)=>{
   assert.equal(q.rwa_ids,'gold')
   return p==='/derivatives'?[{...contract,rwa_id:'gold'}]:
    [{id:'gold',underlying_type:'rwa',open_interest:300,funding_rate:0,open_interest_change_percentage_1h:-3}]
 }})
 const r=await run('perps',{asset:{type:'rwa',id:'gold'}})
 assert.equal(r.interest,300)
 assert.equal(r.history[0].interest,300)
 assert.equal(r.funding,0)
 assert.equal(r.change1,-3)
})
test('Long-tail tokens have holder and trader views without a coin ID',async()=>{
 const run=setup({cg:async p=>({data:{attributes:{holders:p.endsWith('/info')?{count:12}:[{address:'first',percentage:'4.82'}],traders:[{address:'second',realized_pnl_usd:'1.2'}]}}})})
 const input={asset:{type:'token',network:'base',address:'0xtoken'}}
 const r=await run('money',input)
 assert.equal(r.holders[0].share,4.82)
 assert.equal(r.traders[0].realized,1.2)
 assert.equal(r.holderCount,12)
 assert.deepEqual((await run('perps',input)).contracts,[])
})
test('Wallet tracker validates chains and preserves balances if trade history fails',async()=>{
 const run=setup({cg:async p=>p.endsWith('/balances')?{data:{attributes:{balances:[
  {network:'solana',token_type:'native',balance:'2',price_usd:'123',symbol:'SOL'},
  {network:'solana',address:'unpriced',balance:'9',symbol:'TEST'}
 ],total_holdings:2}}}:unavailable()})
 const w={network:'solana',address:'11111111111111111111111111111112'}
 await assert.rejects(run('watch',{...w,active:true,address:'111111111111111111111111111111111'}),{status:400})
 await assert.rejects(run('watch',{...w,active:true,network:'eth'}),{status:400})
 await run('watch',{...w,active:true})
 const r=await run('wallet',w)
 assert.equal(r.totalUsd,246)
 assert.equal(r.partial,true)
 assert.equal(r.tradesAvailable,false)
 assert.equal(r.holdings[0].asset.id,'solana')
 assert.equal(r.holdings[1].valueUsd,null)
})
test('Unavailable wallet balances remain unknown when trade history is empty',async()=>{
 const run=setup({cg:async p=>p.endsWith('/trades')?{data:[]}:unavailable()})
 const w={network:'base',address:'0x'+'a'.repeat(40)}
 await run('watch',{...w,active:true})
 const r=await run('wallet',w)
 assert.equal(r.balancesAvailable,false)
 assert.equal(r.totalUsd,null)
 assert.equal(r.tradesAvailable,true)
})
test('Private wallet list is device-scoped, supports follow, query and remove',async()=>{
 const run=setup({cg:async p=>p.endsWith('/pnl')?{data:{attributes:{total_realized_pnl_usd:98}}}:{data:[]}})
 const w={network:'solana',address:'So11111111111111111111111111111111111111112'}
 assert.equal((await run('watch',{...w,active:true})).wallets.length,1)
 assert.equal((await run('wallet',w)).realized,98)
 assert.deepEqual((await run('wallets',{},'device-b')).wallets,[])
 await assert.rejects(run('wallet',w,'device-b'),{status:404})
 assert.deepEqual((await run('watch',{...w,active:false})).wallets,[])
 await assert.rejects(run('watch',{...w,address:'../bad',active:true}),{status:400})
})
test('Research fallback excludes missing observations. AI receives question and aggregate metrics only',async()=>{
 const sample=async()=>({usd:88,at:1730000000000})
 const brief=await setup({price:sample})('research')
 assert.equal(brief.mode,'Market snapshot')
 assert.equal(brief.answer,'Market price $88.')
 const generated=await setup({price:sample,ai:async (_,context)=>{
   assert.equal(context.question,'Price?')
   assert.equal(context.metrics.spotUsd,88)
   assert.equal(context.wallets,undefined)
   return 'Price $88.'
 }})('research',{question:'Price?'})
 assert.equal(generated.mode,'AI research')
 assert.equal(generated.answer,'Price $88.')
 await assert.rejects(setup()('research'),{status:503})
})
import {checkWhales,hasWhaleRules} from './intelligence.mjs'
import {score,heat,tape} from './intelligence-feeds.mjs'
test('Stress scores include only observed metrics, cap outliers and require two valid inputs',()=>{
 assert.equal(score({change:0,range:null}).value,null)
 assert.equal(score({change:-100,drawdown:-15,oiChange:null}).value,75)
 assert.equal(score({change:0,drawdown:0}).value,0)
})
test('Whale alerts ignore old or anomalous swaps, deduplicate by hash and isolate devices',async()=>{
 const db=new DatabaseSync(':memory:')
 init(db)
 const base={asset:{type:'token',network:'solana',address:'mint',symbol:'COIN'},enabled:true,minimumUsd:5000}
 const ctx={db,device:'a',method:'POST',path:'/intelligence/whale-rule',body:base,fail}
 await handle(ctx)
 assert.equal(hasWhaleRules(ctx),true)
 const since=Date.now()
 const event=(hash,size,ms,anomalous=false)=>({attributes:{tx_hash:hash,volume_in_usd:size,block_timestamp:new Date(ms).toISOString(),from_token_address:'mint',is_anomalous:anomalous}})
 ctx.cg=async()=>({data:[event('old',9500,since-200),event('tooSmall',300,since+1),event('new',8100,since+5),event('new',8500,since+10),event('bad',60000,since+10,true)]})
 assert.deepEqual(await checkWhales({...ctx,device:'b'}),[])
 const alerts=await checkWhales(ctx)
 assert.equal(alerts.length,1)
 assert.match(alerts[0].title,/COIN/)
 assert.match(alerts[0].body,/Sell/)
 assert.deepEqual(await checkWhales(ctx),[])
 await handle({...ctx,body:{...base,enabled:false}})
 assert.equal(hasWhaleRules(ctx),false)
 await assert.rejects(handle({...ctx,body:{...base,minimumUsd:-1}}),{status:400})
})
test('Whale fallback labels the pool and infers the wallet side from token addresses',async()=>{
 const ctx={cg:async path=>{
  if(path.endsWith('/pools'))return {data:[{attributes:{address:'p',name:'single pool'}}]}
  if(path.includes('/pools/p/'))return {data:[{attributes:{to_token_address:'mint',tx_hash:'tx',volume_in_usd:11234,block_timestamp:'2026-11-03T03:00:00Z'}}]}
  throw Object.assign(new Error('Key needed'),{status:403})
 },fail}
 const result=await tape(ctx,{network:'solana',address:'mint'},1000)
 assert.equal(result.scope,'single pool')
 assert.equal(result.trades[0].side,'Buy')
})
test('Bybit map bins true reports by timestamp, price and side, dropping outliers and malformed rows',()=>{
 const now=1800000000000
 const long={S:'Buy',p:'10',v:'50',T:now}
 const r=heat([long,{...long,S:'Sell',T:now-300000,v:'20',p:'12'},{...long,T:now-3600000},{...long,S:'invalid'},{...long,v:'NaN'}],now)
 assert.equal(r.count,2)
 assert.equal(r.rows[0].bins[11],500)
 assert.equal(r.rows[1].bins[10],240)
 assert.equal(r.levels[0].bins[10],240)
 assert.equal(r.levels[1].bins[11],500)
 assert.equal(heat([long],now).levels[0].bins[11],500)
 assert.equal(heat([],now).levels.length,0)
})
test('Pulse and research include personalized manual holdings locally and exclude them from AI prompts',async()=>{
 const db=new DatabaseSync(':memory:')
 init(db)
 db.exec("CREATE TABLE daily_assets(device TEXT,key TEXT,watched INTEGER,quantity REAL); INSERT INTO daily_assets VALUES('a','coin:solana',1,3.25)")
 let seen
 const ctx={db,fail,device:'a',method:'POST',path:'/intelligence/research',body:{asset},ai:async (_,context)=>{seen=context;return 'Summary'},price:async()=>({usd:60}),
  cg:async path=>{
   if(path==='/coins/solana')return {market_data:{current_price:{usd:60},price_change_percentage_24h:1}}
   if(path==='/global')return {data:{fear_and_greed_index:{value:0,sentiment:'extreme_fear'}}}
   if(path.endsWith('/market_chart'))return {prices:[[0,110],[1,70],[2,80]]}
   throw Error('unsupported')
  }}
 const r=await handle(ctx)
 assert.equal(r.signal.exposureUsd,195)
 assert.equal(r.signal.fear,0)
 assert.ok(r.signal.risk.value>0)
 assert.equal(seen.metrics.marketFearAndGreed,0)
 assert.doesNotMatch(JSON.stringify(seen),/3\.25|exposureUsd|watched|personal/)
})
test('Unlisted tokens estimate drawdown from completed traded bars only',async()=>{
 const now=Math.floor(Date.now()/1000)
 const run=setup({cg:async path=>{
  if(path.endsWith('/pools'))return {data:[{attributes:{address:'pool',token_price_usd:'10',price_change_percentage:{h24:'3'}}}]}
  if(path.endsWith('/ohlcv/hour'))return {data:{attributes:{ohlcv_list:[
    [now-100,0,0,0,1,100],[now-4000,0,0,0,10,100],[now-8000,0,0,0,5,0],[now-12000,0,0,0,20,100]
  ]}}}
  throw Error('unsupported')
 }})
 const result=await run('pulse',{asset:{type:'token',network:'solana',address:'mint'}})
 assert.equal(result.risk.value,60)
 assert.equal(result.risk.factors[1].value,-50)
})
