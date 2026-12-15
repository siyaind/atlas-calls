import test from 'node:test'
import assert from 'node:assert/strict'
import {earningsCalendar,nextEarnings} from './earnings.mjs'
import {handle} from './rwa.mjs'
const now=Date.parse('2026-12-15T11:00Z')
const nike={id:'nike',name:'Nike',asset_type:'stock',symbol:'nke'}
const apple={id:'apple',name:'Apple',asset_type:'stock',symbol:'aapl'}
const vendor=async()=>({earningsCalendar:[{symbol:'AAPL',date:'2027-01-21',hour:'amc',epsEstimate:0}]})

test('issuer date survives a reference feed outage and needs no vendor key',async()=>{
 const c=await earningsCalendar(nike,null,null,now,'')
 assert.equal(c.status,'scheduled')
 assert.equal(c.event.date,'2026-12-17')
 assert.equal(c.event.period,'After close')
 assert.equal(c.event.estimated,false)
 assert.equal(new URL(c.url).hostname,'investors.nike.com')
 const data=await handle({path:'/rwa/compare',method:'GET',q:{id:'nike'},now:()=>now,
   cg:async()=>nike,referenceProvider:async()=>{throw Error('offline')}})
 assert.equal(data.ref,null)
 assert.equal(data.calendar.event.date,c.event.date)
})

test('issuer and ticker collisions fail closed, including conflicting reference quotes',async()=>{
 for(const wrong of [{id:'different'},{name:'Apple Oil'},{symbol:'APPL'},{asset_type:'etf'}]){
   const c=await earningsCalendar({...apple,...wrong},{symbol:'AAPL'},vendor,now,'test')
   assert.equal(c.status,'unsupported')
   assert.equal(c.event,null)
 }
 assert.equal((await earningsCalendar(nike,{symbol:'ABC'},vendor,now,'test')).event,null)
})

test('scheduled dates expire, respect the 90-day window and retain source provenance',async()=>{
 const wfc={id:'wells-fargo',name:'Wells Fargo',asset_type:'stock',symbol:'wfc'}
 const get=date=>earningsCalendar(wfc,null,null,Date.parse(date),'')
 assert.equal((await get('2026-09-01')).event,null)
 assert.equal((await get('2027-01-14')).event.estimated,true)
 const later=await get('2027-01-15')
 assert.equal(later.event.date,'2027-04-13')
 assert.match(later.url,/Announces-2027/)
 assert.equal((await get('2028-01-15')).event,null)
 assert.equal((await earningsCalendar(nike,null,null,Date.parse('2026-12-18'),'')).event,null)
})

test('Finnhub keeps live coverage, missing access and outages have distinct states',async()=>{
 const get=read=>earningsCalendar(apple,{symbol:'AAPL'},read,now,'test')
 const c=await get(vendor)
 assert.equal(c.source,'Finnhub')
 assert.equal(c.event.epsEstimate,0)
 assert.equal(c.event.estimated,true)
 assert.equal((await get(async()=>({earningsCalendar:[]}))).status,'none')
 assert.equal((await get(async()=>{throw Error('offline')})).status,'unavailable')
 const ir=await earningsCalendar(apple,null,null,now,'')
 assert.equal(ir.status,'unsupported')
 assert.equal(ir.url,'https://investor.apple.com/')
 assert.equal(ir.event,null)
 const conflicting=async()=>({earningsCalendar:[{symbol:'NKE',date:'2026-12-16'}]})
 const official=await earningsCalendar(nike,{symbol:'NKE'},conflicting,now,'test')
 assert.equal(official.event.date,'2026-12-17')
 assert.equal(official.source,'Nike')
 assert.equal(nextEarnings([null,{symbol:'NKE',date:'2027-02-30'}],'NKE','2026-12-15','2027-03-15'),null)
})
