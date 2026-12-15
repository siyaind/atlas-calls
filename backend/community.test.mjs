import {test} from 'node:test'
import assert from 'node:assert/strict'
import {DatabaseSync} from 'node:sqlite'
import {generateKeyPairSync, sign} from 'node:crypto'
import * as calls from './calls.mjs'
import * as community from './community.mjs'

const HOUR=3600000
function user() {
  const {privateKey,publicKey}=generateKeyPairSync('ed25519')
  const bytes=publicKey.export({format:'der',type:'spki'}).subarray(-32)
  let n=BigInt('0x'+bytes.toString('hex')), wallet=''
  while(n) {
    wallet='123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz'[Number(n%58n)]+wallet
    n/=58n
  }
  return {wallet:'1'.repeat(bytes.findIndex(x=>x!==0))+wallet, privateKey}
}
function fixture(t) {
  const db=new DatabaseSync(':memory:')
  calls.init(db); community.init(db)
  t.after(()=>db.close())
  let clock=Date.UTC(2026,11,14)
  const users=[user(),user(),user()]
  const state={db,users,advance(ms){clock+=ms},price:100}
  const ctx=i=>({wallet:users[i]?.wallet||'',device:'d'+i,db,now:()=>clock,
    price:async(a,at)=>({usd:a.id==='solana'?50:state.price,at:at??clock}),
    fail:(status,msg)=>{throw Object.assign(Error(msg),{status})}})
  state.view=(i,group='')=>community.handle({...ctx(i),method:'GET',path:'/community',q:{group}})
  state.public=(i=-1,caller='')=>community.handle({...ctx(i),method:'GET',path:'/community/public',q:{caller}})
  state.send=(i,action,body)=>community.handle({...ctx(i),method:'POST',path:'/community/'+action,body})
  state.submit=async(i,decision='follow',id='bitcoin',terms={})=>{
    const draft=await calls.handle({...ctx(i),method:'POST',path:'/calls/challenge',
      body:{asset:{id,type:'coin',symbol:id==='bitcoin'?'BTC':'ETH',name:id},decision,...terms}})
    const signature=sign(null,Buffer.from(draft.message),users[i].privateKey).toString('base64')
    return (await calls.handle({...ctx(i),method:'POST',path:'/calls',body:{id:draft.id,signature,...terms}})).call
  }
  return state
}

test('legacy proofs, longer signed horizons and private journal isolation',async t=>{
  const f=fixture(t)
  await f.send(0,'profile',{enabled:true,name:'Caller'})
  const first=await f.submit(0)
  f.db.prepare("UPDATE calls SET record=json_remove(record,'$.hours') WHERE id=?").run(first.id)
  const second=await f.submit(0,'follow','ethereum',{hours:24,benchmark:'USD',source:'secret desk',reason:'secret thesis'})
  f.advance(24*HOUR)
  f.price=150
  const view=await f.public(1)
  assert.equal(view.board[0].rankScored,1)
  assert.equal(view.board[0].scored,2)
  assert.deepEqual(view.feed.map(r=>r.hours),[24,1])
  assert.doesNotMatch(JSON.stringify(view),/secret desk|secret thesis/)
  f.db.prepare("UPDATE calls SET record=json_set(record,'$.hours',4,'$.dueAt',?) WHERE id=?")
    .run(second.createdAt+4*HOUR,second.id)
  assert.equal((await f.public()).feed.length,1)
})

test('private membership, owner-only expiring invitations, one use and removal',async t=>{
  const {send,view,advance}=fixture(t)
  await assert.rejects(view(-1),{status:401})
  const {group}=await send(0,'create',{name:'Momentum'})
  await assert.rejects(view(1,group),{status:403})
  const first=await send(0,'invite',{group})
  advance(24*HOUR)
  await assert.rejects(send(1,'join',first),{status:404})
  const second=await send(0,'invite',{group})
  await send(1,'join',second)
  await assert.rejects(send(2,'join',second),{status:404})
  await assert.rejects(send(1,'invite',{group}),{status:403})
  assert.equal((await view(1,group)).group.members.length,2)
  await send(1,'leave',{group})
  await assert.rejects(view(1,group),{status:403})
  await send(0,'leave',{group})
  assert.equal((await view(0)).groups.length,0)
})

test('private history stays private, opt-in shares new signatures, outcomes use fixed expiry, revocation hides them',async t=>{
  const f=fixture(t)
  const {send,view,submit,advance}=f
  const {group}=await send(0,'create',{name:'Circle'})
  await send(1,'join',await send(0,'invite',{group}))
  await submit(0,'pass','ethereum')
  await send(0,'sharing',{group,enabled:true})
  await submit(0)
  const pending=await view(1,group)
  assert.equal(pending.group.calls.length,1)
  assert.equal(pending.group.calls[0].symbol,'BTC')
  assert.equal(pending.group.calls[0].status,'pending')
  assert.equal(pending.personal.count,0)
  f.price=125; advance(HOUR+1000)
  const done=await view(1,group)
  assert.equal(done.group.calls[0].correct,true)
  assert.equal(done.group.calls[0].edgePct,25)
  assert.equal(done.group.members.find(r=>r.wallet===f.users[0].wallet).accuracy,100)
  const own=(await view(0)).personal
  assert.equal(own.accuracy,50)
  assert.equal(own.pass.wins,0)
  assert.equal(own.follow.wins,1)
  await send(0,'sharing',{group,enabled:false})
  assert.equal((await view(1,group)).group.calls.length,0)
  await send(0,'sharing',{group,enabled:true})
  assert.equal((await view(1,group)).group.calls.length,0)
})

test('tampered or unsigned decisions never count toward a profile or group',async t=>{
  const {send,view,submit,db}=fixture(t)
  const {group}=await send(0,'create',{name:'Proof'})
  await send(0,'sharing',{group,enabled:true})
  const call=await submit(0)
  for(const edited of [{signature:''},{decision:'pass'},{dueAt:call.dueAt-1},{asset:{...call.asset,id:'unrelated'}}]){
    db.prepare('UPDATE calls SET record=? WHERE id=?').run(JSON.stringify({...call,...edited}),call.id)
    const result=await view(0,group)
    assert.equal(result.personal.count,0)
    assert.deepEqual(result.group.calls,[])
  }
})

test('missing prices and ties do not count as wins or losses',async t=>{
  const f=fixture(t)
  await f.submit(0)
  f.advance(HOUR)
  f.price=NaN
  const record=(await f.view(0)).personal
  assert.equal(record.unavailable,1)
  assert.equal(record.accuracy,null)
  f.price=100
  f.advance(65000)
  const tie=(await f.view(0)).personal
  assert.equal(tie.tied,1)
  assert.equal(tie.scored,0)
  assert.equal(tie.accuracy,null)
})

test('publication requires consent, excludes prior and group-only calls, and can be revoked',async t=>{
  const f=fixture(t)
  const caller=f.users[0].wallet
  await assert.rejects(f.send(-1,'profile',{enabled:true,name:'guest'}),{status:401})
  const g=await f.send(0,'create',{name:'Private'})
  await f.send(0,'sharing',{...g,enabled:true})
  const old=await f.submit(0,'follow','ethereum')
  assert.deepEqual((await f.public()).board,[])
  await f.send(0,'profile',{enabled:true,name:'Nova'})
  assert.equal((await f.public(-1,caller)).selected.count,0)
  await f.submit(0)
  await f.send(0,'profile',{enabled:true,name:'Rose'})
  const visible=await f.public(-1,caller)
  assert.equal(visible.selected.name,'Rose')
  assert.equal(visible.feed.length,1)
  assert.equal(visible.selected.calls[0].symbol,'BTC')
  assert(!JSON.stringify(visible).includes(old.id))
  assert(!JSON.stringify(visible).includes(g.group))
  assert.equal(visible.selected.rank,null)
  await f.send(1,'follow',{caller,enabled:true})
  assert.equal((await f.public(1)).following.length,1)
  assert.equal((await f.public(2)).following.length,0)
  await f.send(0,'profile',{enabled:false})
  assert.equal((await f.public(1,caller)).selected,null)
  assert.equal((await f.public(1)).feed.length,0)
  await f.send(0,'profile',{enabled:true,name:'Nova'})
  assert.equal((await f.public(1,caller)).selected.count,0)
  assert.equal((await f.public(1,caller)).selected.following,false)
  assert.equal((await f.view(0,g.group)).group.calls.length,2)
})

test('personalized ranking is viewer-specific, ignores private signers and excludes followed profiles',async t=>{
  const f=fixture(t)
  for (const i of [0,1]) await f.send(i,'profile',{enabled:true,name:'User '+i})
  await f.submit(0,'follow','ethereum')
  await f.submit(1)
  await f.submit(2)
  const caller=f.users[1].wallet
  const matches=(await f.public(2)).recommended
  assert.equal(matches[0].wallet,caller)
  assert.equal(matches[0].sharedMarkets,1)
  assert.equal((await f.public()).recommended[0].sharedMarkets,0)
  await assert.rejects(f.send(1,'follow',{caller,enabled:true}),{status:400})
  await assert.rejects(f.send(0,'follow',{caller:f.users[2].wallet,enabled:true}),{status:404})
  await f.send(2,'follow',{caller,enabled:true})
  assert.equal((await f.public(2)).recommended.length,1)
  await f.send(2,'follow',{caller,enabled:false})
  assert.equal((await f.public(2)).following.length,0)
})

test('risk-adjusted board requires 3 scored decisions and rejects altered signatures',async t=>{
  const f=fixture(t)
  await f.send(0,'profile',{enabled:true,name:'A'})
  for(let i=0;i<3;i++){
    await f.submit(0)
    f.price+=5
    f.advance(HOUR+1)
    const row=(await f.public(1)).board[0]
    assert.equal(row.scored,i+1)
    assert.equal(row.rank,i===2 ? 1 : null)
  }
  assert((await f.public()).board[0].reputation>0)
  f.db.prepare("UPDATE calls SET record=json_set(record,'$.signature','') WHERE rowid=1").run()
  const board=await f.public()
  assert.equal(board.feed.length,2)
  assert.equal(board.board[0].rank,null)
  const mixed=[{correct:true},{correct:true}]
  const low=community.reputation([...mixed,{correct:false,edgePct:1}])
  const high=community.reputation([...mixed,{correct:false,edgePct:20}])
  assert(low.reputation>high.reputation)
})
