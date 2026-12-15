import test from 'node:test'
import assert from 'node:assert/strict'
import {walletSwaps,unlockRows} from './widget-data.mjs'
import {handle} from './intelligence.mjs'
import {handle as screen} from './discovery.mjs'
import {fail} from './data.mjs'
import {DatabaseSync} from 'node:sqlite'
import {init} from './intelligence.mjs'

test('a widget can read only its followed wallets and never needs balances or P&L',async()=>{
 const db=new DatabaseSync(':memory:')
 init(db)
 const requests=[]
 const w={address:'So11111111111111111111111111111111111111112',network:'solana'}
 const ctx={db,device:'widget',method:'POST',path:'/intelligence/wallet',body:{...w,widget:true},fail,
    cg:async path=>{requests.push(path);return {data:[]}}}
 await handle({...ctx,path:'/intelligence/watch',body:{...w,active:true}})
 await assert.rejects(handle({...ctx,device:'other'}),{status:404})
 assert.deepEqual(await handle(ctx),{tradesAvailable:true,trades:[]})
 await handle({...ctx,path:'/intelligence/watch',body:{...w,active:false}})
 await assert.rejects(handle(ctx),{status:404})
 assert.deepEqual(requests,['/onchain/networks/solana/wallets/'+w.address+'/trades'])
 db.close()
})

test('wallet rows preserve input and output, use address identities and keep swaps without metadata',async()=>{
 const a='So11111111111111111111111111111111111111112'
 const b='so11111111111111111111111111111111111111112'
 const trades=[{attributes:{tx_hash:'transaction',block_timestamp:'2026-11-01T12:30:00Z',from_token_address:a,to_token_address:b,from_token_amount:'0.002',to_token_amount:0,volume_in_usd:null}}]
 const holdings=[{asset:{address:a,symbol:'AAA'}}]
 let url
 const ctx={cg:async path=>{url=path;return {data:[{attributes:{address:b,symbol:'BBB'}}]}}}
 const [r]=await walletSwaps(ctx,'solana',holdings,trades)
 assert.equal(url,'/onchain/networks/solana/tokens/multi/'+b)
 assert.equal(r.from.symbol,'AAA')
 assert.equal(r.to.symbol,'BBB')
 assert.equal(r.to.amount,0)
 assert.equal(r.from.amount,.002)
 assert.equal(r.value,null)
 assert.equal(r.hash,'transaction')
 const [fallback]=await walletSwaps({cg:async()=>{throw Error('offline')}},'solana',holdings,trades)
 assert.equal(fallback.to.symbol,'')
 assert.equal(fallback.to.address,b)
})

test('news uses news-only filters and keeps the source link with no guides',async()=>{
 const ctx={method:'POST',path:'/intelligence/pulse',body:{asset:{id:'solana',type:'coin'},widget:true},fail}
 let query
 const article={title:'Headline',posted_at:'2026-12-13T03:00:00Z',url:'https://example.com/a',source_name:'Paper'}
 const r=await handle({...ctx,cg:async(path,q)=>{
    if(path==='/news'){query=q;return {data:[article,{...article,type:'guide'},{...article,url:'javascript:void'}]}}
    return {solana:{usd_24h_change:-1.3}}
 }})
 assert.equal(query.type,'news')
 assert.equal(query.coin_id,'solana')
 assert.equal(r.headlines.length,1)
 assert.equal(r.headlines[0].source,'Paper')
 assert.equal(r.change,-1.3)
})
test('screen signals are applied together and report scope',async()=>{
 const ctx={method:'POST',path:'/discover',body:{mode:'coins',signals:{oi:1,funding:-1}},fail,cg:async path=>
   path==='/coins/megafilter'?[{id:'bitcoin'},{id:'solana'}]:
   ['bitcoin','solana'].map((id,i)=>({id,underlying_type:'coin',funding_rate:i?-.01:.01,open_interest_change_percentage_24h:2}))}
 const d=await screen(ctx)
 assert.equal(d.signalsApplied,true)
 assert.equal(d.examined,2)
 assert.deepEqual(d.rows.map(r=>r.asset.id),['solana'])
 ctx.body.signals.oi=4
 await assert.rejects(screen(ctx),{status:400})
})
test('unlock dates require future events and actual amounts',()=>{
 const data=[['A','2026-05-01',10],['B','2026-06-01',20],['C','2026-07-01',0],['D',null,25]].map(([tokenSymbol,unlockDate,totalCliffAmount])=>({tokenSymbol,upcomingEvent:{unlockDate,cliffUnlocks:{totalCliffAmount}}}))
 assert.deepEqual(unlockRows(data,Date.parse('2026-05-15')).map(r=>r.symbol),['B'])
})
test('widget perps reads omit database writes',async()=>{
 const d=await handle({path:'/intelligence/perps',method:'POST',body:{widget:true,asset:{type:'coin',id:'solana'}},fail,
    cg:async p=>p==='/derivatives'?[]:[{id:'solana',underlying_type:'coin',open_interest:125,open_interest_change_percentage_1h:3}]})
 assert.equal(d.interest,125)
 assert.equal(d.change1,3)
 assert.deepEqual(d.history,[])
})
