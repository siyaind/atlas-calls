import {test} from 'node:test'
import assert from 'node:assert/strict'
import {DatabaseSync} from 'node:sqlite'
import {corporate,nominalGap,correlation} from './rwa-insights.mjs'
import {init,handle,checkPremiums,exchangeQuote} from './rwa.mjs'
import {fail} from './data.mjs'

test('historical distributions and splits have separate units and reject future actions',()=>{
 const now=Date.UTC(2026,1,10)
 const seconds=now/1000
 const rows=corporate({dividends:{one:{date:seconds-86400,amount:0.12},future:{date:seconds+86400,amount:21}},splits:{one:{date:seconds,numerator:2,denominator:1}},capitalGains:{old:{date:seconds-500*86400,amount:14}}},now)
 assert.equal(rows.length,2)
 assert.equal(rows[0].ratio,'2 for 1')
 assert.equal(rows[1].amount,0.12)
})
test('matched return correlations require valid completed days and nonconstant prices',()=>{
 const now=Date.UTC(2026,1,10)
 const a=Array.from({length:35},(_,i)=>[now-(35-i)*86400000,100+Math.sin(i)])
 const b=a.map(([t,p])=>[t+5000,p*2])
 assert.ok(Math.abs(correlation(a,b,now).r-1)<1e-9)
 assert.equal(correlation(a,b.slice(2,8),now),null)
 assert.equal(correlation(a,b.map(([t])=>[t,2]),now),null)
 assert.equal(correlation(a,b.slice(1),now).count,33)
})
test('alerts require fresh readings and notify once per threshold crossing per device',async t=>{
 const db=new DatabaseSync(':memory:')
 init(db)
 t.after(()=>db.close())
 let price=102,stale=false
 const base={db,device:'d1',fail,cg:async path=>path==='/coins/markets'?[{id:'example-a',current_price:price,last_updated:new Date().toISOString()}]:{id:'example',name:'Example',symbol:'example',asset_type:'stock',tokens:[{symbol:'ex',name:'Ex',id:'example-a'}]},referenceProvider:async()=>({symbol:'EX',priceUsd:100,unit:'share',session:'Regular session',source:'example',stale,at:Date.now()})}
 const request={...base,path:'/rwa/alert',method:'POST',body:{id:'example',token:'example-a',enabled:true,threshold:1}}
 await handle(request)
 assert.equal((await checkPremiums({...base,device:'d2'})).length,0)
 assert.match((await checkPremiums(base))[0].title,/Premium/)
 await handle(request)
 assert.equal((await checkPremiums(base)).length,0)
 price=100
 assert.equal((await checkPremiums(base)).length,0)
 stale=true; price=97
 await assert.rejects(handle(request),{status:422})
 const unavailable=await checkPremiums(base)
 assert.equal(unavailable.length,0)
 assert.equal(unavailable.partial,true)
 stale=false
 assert.match((await checkPremiums(base))[0].title,/Discount/)
 await handle({...request,body:{...request.body,enabled:false}})
 assert.equal(db.prepare('SELECT count(*) AS n FROM rwa_rules').get().n,0)
 assert.equal(nominalGap(1,{priceUsd:0}),null)
 await assert.rejects(handle({...request,body:{...request.body,token:'bad'}}))
})
test('supported class names can match only the corresponding exchange symbol',()=>{
 const r={symbol:'googl',name:'Alphabet Class A',asset_type:'stock'}
 const m={currency:'USD',symbol:'GOOGL',longName:'Alphabet Inc.',exchangeName:'NMS',instrumentType:'EQUITY',regularMarketPrice:22,regularMarketTime:50}
 assert.equal(exchangeQuote(r,m).symbol,'GOOGL')
 assert.equal(exchangeQuote(r,{...m,symbol:'GOOG'}),null)
})
