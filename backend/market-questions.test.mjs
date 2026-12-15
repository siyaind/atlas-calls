import {test} from 'node:test'
import assert from 'node:assert/strict'
import {DatabaseSync} from 'node:sqlite'
import {init} from './everyday.mjs'
import {handle,personalQuery} from './discovery.mjs'
import {chartAnalysis} from './levels.mjs'
import {fail} from './data.mjs'

const sol={type:'coin',name:'Solana',id:'solana',symbol:'SOL'}
const eth={type:'coin',name:'Ethereum',id:'ethereum',symbol:'ETH'}
const btc={type:'coin',name:'Bitcoin',id:'bitcoin',symbol:'BTC'}
const catalog=[sol,btc,eth]
const mint='So11111111111111111111111111111111111111112'
const now=Date.now()
const cg=async (path,q)=>{
 if(path==='/coins/list')return catalog
 if(path==='/coins/solana')return {...sol,market_data:{current_price:{usd:23}}}
 if(path==='/coins/solana/market_chart')return {prices:Array.from({length:36},(_,i)=>[now-(35-i)*60000,23+Math.cos(i)])}
 if(path==='/coins/markets'||path==='/coins/megafilter')return catalog.map((a,i)=>({...a,current_price:23+i,market_cap:1e8,total_volume:3e7,price_change_percentage_24h:i-1,price_change_percentage_7d_in_currency:-i}))
 if(path==='/derivatives/underlyings')return [sol,btc].map((a,i)=>({...a,underlying_type:'coin',funding_rate:i?0.003:-0.01,open_interest:1e6,open_interest_change_percentage_24h:4}))
 if(path==='/derivatives')return [{coin_id:'solana',market:'Binance',exchange_id:'binance_futures',symbol:'SOLUSDT',funding_rate:0.02,contract_type:'perpetual'},
 {coin_id:'bitcoin',market:'Other',funding_rate:4,contract_type:'perpetual'}]
 if(path.endsWith('/trades')){
  return {data:[120000,180000,8000,900000].map((n,i)=>({attributes:{block_timestamp:new Date(now-(i===3?9e7:9000)).toISOString(),
    volume_in_usd:n,tx_hash:'tx'+i,[i===1?'from_token_address':'to_token_address']:mint}}))}
 }
 if(path==='/simple/price')return {solana:{usd:50},ethereum:{usd:200}}
 throw Error('No data for '+path)
}
function ask(query,contextAsset,extra={}){
 return handle({method:'POST',path:'/discover',body:{mode:'ask',query,contextAsset},fail,cg,now:()=>now,
  ai:()=>{throw Error('LLM called')},...extra})
}
test('token sheet supplies context, explicit tickers take precedence, contract funding is scoped',async()=>{
 const a=await ask('What’s the funding rate?',sol)
 assert.equal(a.rows[0].asset.id,'solana')
 assert.match(a.text,/-0.01000%/)
 assert.match(a.rows[0].insight,/1 of 1 reporting/)
 const b=await ask('BTC funding',sol)
 assert.equal(b.rows[0].asset.id,'bitcoin')
 assert.match(b.text,/\+0.00300%/)
 assert.equal((await ask('whales')).rows,undefined)
})
test('whale samples enforce direction, cutoff and minimum',async()=>{
 const out=await ask('SOL whale activity over $100k')
 assert.match(out.rows[0].insight,/2 swaps over \$100,000/)
 assert.match(out.text,/Net selling \$60K/)
})
test('comparison selects the requested period, without guessing missing funding',async()=>{
 const out=await ask('Compare SOL and ETH funding 7d')
 assert.equal(out.rows.length,2)
 assert.match(out.text,/SOL leads ETH by 2.00 percentage points over 7d/)
 assert.match(out.rows[1].insight,/unavailable/)
 const contextual=await ask('compare with BTC',sol)
 assert.deepEqual(contextual.rows.map(x=>x.asset.id),['solana','bitcoin'])
})
test('multi-condition checks keep unknown data separate from false',async()=>{
 const yes=await ask('SOL negative funding and rising open interest')
 assert.match(yes.text,/All requested/)
 assert.match((await ask('SOL positive funding and rising OI')).text,/not all met/)
 assert.match((await ask('ETH positive funding and rising OI')).text,/Insufficient/)
 const out=await ask('coins with negative funding and rising open interest')
 assert.deepEqual(out.rows.map(x=>x.asset.id),['solana'])
 assert.match(out.text,/1 of 3/)
})
test('exposure reads only this installation, omits addresses and writes no portfolio history',async()=>{
 const db=new DatabaseSync(':memory:')
 init(db)
 for(const a of [sol,eth])db.prepare('INSERT INTO daily_assets(device,key,asset,quantity) VALUES(?,?,?,?)').run('a','coin:'+a.id,JSON.stringify(a),1)
 assert(personalQuery('my SOL exposure'))
 const p=await ask('my SOL exposure',null,{db,device:'a'})
 assert.equal(p.rows[0].weight,20)
 assert.equal(p.rows[0].value,50)
 assert.equal(p.wallet,undefined)
 assert.match((await ask('my portfolio exposure',null,{db,device:'b'})).text,/No holdings/)
 assert.equal(db.prepare('SELECT count(*) n FROM portfolio_values').get().n,0)
 db.close()
})
test('analysis labels repeated levels and handles stale or unpriced windows',()=>{
 const points=[101,99,95,99,101,105,103,98,95.1,97,99,105.2,103,101,100]
 const times=points.map((_,i)=>now-(points.length-1-i)*86400000/14)
 const r=chartAnalysis({points,times,price:100},'1',now)
 assert.equal(r.support.touches,2)
 assert.equal(r.resistance.touches,2)
 assert.match(r.text,/24 hours/)
 assert.match(chartAnalysis({points,times,price:100},'1',now+3e7).text,/unavailable/)
 assert.equal(chartAnalysis({points,times,price:null},'1',now).support,undefined)
})

test('Ask audit: quotes, shorthand, combined signals and explicit assets in context',async()=>{
 const price=await ask('SOL price')
 assert.match(price.text,/\$23/)
 for(const q of ['SOL v ETH','SOL vs ETH']){
  const r=await ask(q,btc)
  assert.deepEqual(r.rows.map(x=>x.asset.id),['solana','ethereum'])
 }
 const levels=await ask('buy SOL support resistance')
 assert.match(levels.text,/support|level|chart/i)
 const sample=await ask('SOL funding and whales')
 assert.match(sample.text,/funding/i)
 assert.match(sample.text,/net selling/i)
 assert.match((await ask('BTC negative funding rising OI')).text,/not all met/)
 const screen=await ask('Which AI coins above $10 million market cap trade the most?')
 assert.equal(screen.intent,'coins')
})
test('Ask audit: draft only, explicit target and direction, context and conflict checks',async()=>{
 const alert=await ask('alert me if SOL drops below $110',btc)
 assert.equal(alert.action,'alert')
 assert.deepEqual(alert.draft,{direction:'below',target:110})
 assert.match(alert.text,/already at or below/i)
 assert.equal(alert.rows[0].asset.id,'solana')
 assert.deepEqual((await ask('notify above $1.5k',sol)).draft,{direction:'above',target:1500})
 assert.match((await ask('SOL above 100 and below 90')).text,/conflict/)
 assert.equal((await ask('SOL above 100 and below 90')).rows[0].asset.id,'solana')
 assert.equal((await ask('alert SOL')).rows[0].asset.id,'solana')
 for(const q of ['never alert SOL below 33','SOL over 10 or below 9','alert SOL above 0','alert SOL above 5%','alert me if SOL falls']){
  assert.equal((await ask(q)).draft,undefined,q)
 }
 for(const q of ['what is the risk of SOL?','SOL risk','how risky is it?'])assert.equal((await ask(q,sol)).action,'risk',q)
 assert.equal((await ask('SOL buy or pass')).action,'call')
 assert.equal((await ask('my portfolio risk')).action,'portfolioRisk')
 assert.equal((await ask('my calls')).action,'calls')
})
test('Ask audit: explicit stock cue uses the underlying and verified token pair',async()=>{
 const apple={id:'apple',name:'Apple',asset_type:'stock',symbol:'AAPL'}
 const issuer={id:'apple-x',symbol:'AAPLx',name:'Apple xStock'}
 const extra={referenceProvider:async()=>({priceUsd:202,unit:'share',source:'fixture',at:now,stale:false}),
  cg:async(path)=>path==='/rwas/list'?[apple]:path==='/rwas/apple'?{...apple,tokens:[issuer]}:[{id:issuer.id,current_price:200}]}
 const r=await ask('Apple stock vs AAPLx',null,extra)
 assert.equal(r.action,'issuers')
 assert.match(r.text,/\$202/)
 assert.match(r.text,/\$200/)
 assert.deepEqual(r.rows.map(x=>x.asset.id),['apple','apple-x'])
 assert.equal((await ask('Apple stock vs BAD',null,extra)).rows.length,1)
})
