import {test} from 'node:test'
import assert from 'node:assert/strict'
import {marketSummary} from './summary.mjs'
import {briefRows} from './personal.mjs'
test('market summary omits unavailable data and separates RWA references',()=>{
 const asset={type:'coin'}
 assert.match(marketSummary({asset,price:90,change:-2,low:88,high:100,volume:100,cap:500,fdv:1000}),/Down 2%.*bottom quarter.*20%.*2×/)
 assert.equal(marketSummary({asset,price:1}),'')
 assert.match(marketSummary({asset:{type:'rwa'},price:21}),/underlying/)
 assert.equal(marketSummary({asset,price:null}),'No current price available.')
})
test('dashboard exposes minimal review data, prioritizes watchlist changes and flags partial totals',()=>{
 const p={positions:[{}],unpriced:1,totalUsd:9}
 const rows=briefRows(p,{items:[{change24h:1},{change24h:-3}]},[
 {status:'resolved',dueAt:7,source:'private',asset:{symbol:'BTC'}},
 {status:'resolved',dueAt:6,asset:{symbol:'X'}},
 {status:'pending',dueAt:11},{status:'pending',dueAt:8},{status:'unavailable'}])
 assert.equal(rows.portfolio.partial,true)
 assert.equal(rows.calls.next,8)
 assert.equal(rows.calls.latest.symbol,'BTC')
 assert.equal(rows.calls.unavailable,1)
 assert.equal(rows.watched[0].change24h,-3)
 assert.ok(!JSON.stringify(rows).includes('private'))
})
