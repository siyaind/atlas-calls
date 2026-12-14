import test from 'node:test'
import assert from 'node:assert/strict'
import {generateKeyPairSync, sign} from 'node:crypto'
import {DatabaseSync} from 'node:sqlite'
import {init,handle} from './calls.mjs'

const asset = {id:'bitcoin',type:'coin',symbol:'BTC',name:'Bitcoin'}
const HOUR = 3_600_000
const origin = Date.UTC(2026,11,14,6)
function identity() {
  const {privateKey,publicKey} = generateKeyPairSync('ed25519')
  const raw = publicKey.export({format:'der',type:'spki'}).subarray(-32)
  let n = BigInt('0x'+raw.toString('hex')), wallet=''
  while (n) {
    wallet = '123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz'[Number(n%58n)] + wallet
    n /= 58n
  }
  wallet = '1'.repeat(raw.findIndex(b => b !== 0)) + wallet
  const answer = ({id,message}) => ({id,signature:sign(null,Buffer.from(message),privateKey).toString('base64')})
  return {wallet, answer}
}

function fixture(t) {
  const db = new DatabaseSync(':memory:')
  init(db)
  t.after(() => db.close())
  const state = {time:origin, device:'phone 1',wallet:'', prices:{bitcoin:100,solana:50}, calls:[],pools:[]}
  const request = (path,body) => handle({
    db, device:state.device, now:()=>state.time, method:body?'POST':'GET', path, body, wallet:state.wallet,
    createSession:wallet=>{state.wallet=wallet; return 'opaque'},
    fail:(code,message)=>{throw Object.assign(Error(message),{code})},
    cg:async()=>({data:[{attributes:{address:state.pool}}]}),
    price:async(a,target)=>{
      if(a.type==='token') state.pools.push(a.pool)
      state.calls.push(target)
      return {usd:state.prices[a.id],at:(target??state.time)+(state.offset??0)}
    }
  })
  const owner=identity()
  const connect=async()=>request('/auth/verify',owner.answer(await request('/auth/challenge',{wallet:owner.wallet})))
  const call=async(decision='follow',market=asset)=>{
    const draft=await request('/calls/challenge',{asset:market,decision})
    return request('/calls',owner.answer(draft))
  }
  return {state,request,owner,connect,call}
}

test('login requires valid wallet, message, device, unexpired nonce and single-use signature', async t=>{
  const {state,request,owner}=fixture(t)
  for (const wallet of ['1'.repeat(32),'','0'.repeat(33),'1'.repeat(44),'foo']) {
    await assert.rejects(request('/auth/challenge',{wallet}),{code:400})
  }
  const login=await request('/auth/challenge',{wallet:owner.wallet})
  await assert.rejects(request('/auth/verify',identity().answer(login)),{code:401})
  await assert.rejects(request('/auth/verify',owner.answer({...login,message:'other'})),{code:401})
  const signed=owner.answer(login)
  state.device='phone 2'
  await assert.rejects(request('/auth/verify',signed),{code:409})
  state.device='phone 1'
  assert.deepEqual(await request('/auth/verify',signed),{wallet:owner.wallet,token:'opaque'})
  await assert.rejects(request('/auth/verify',signed),{code:409})
  const expired=await request('/auth/challenge',{wallet:owner.wallet})
  state.time=expired.expires
  await assert.rejects(request('/auth/verify',owner.answer(expired)),{code:409})
})

test('signed decision cannot be swapped, replayed or stacked for one asset',async t=>{
  const {request,owner,connect,call,state}=fixture(t)
  await assert.rejects(request('/calls'),{code:401})
  await connect()
  await assert.rejects(request('/calls/challenge',{asset,decision:'fake'}),{code:400})
  const draft=await request('/calls/challenge',{asset,decision:'follow'})
  await assert.rejects(request('/calls',owner.answer({...draft,message:draft.message.replace('FOLLOW','PASS')})),{code:401})
  await assert.rejects(request('/auth/verify',owner.answer(draft)),{code:409})
  const signed=owner.answer(draft)
  const created=await request('/calls',{...signed,decision:'pass',asset:{id:'other'}})
  assert.equal(created.call.decision,'follow')
  assert.equal(created.call.asset.id,'bitcoin')
  assert.equal(created.call.status,'pending')
  assert.equal(created.call.dueAt,origin+HOUR)
  await assert.rejects(request('/calls',signed),{code:409})
  await assert.rejects(call('pass'),{code:409})
  state.wallet=identity().wallet
  assert.deepEqual(await request('/calls'),{calls:[]})
})

test('Follow and Pass use the same benchmark and frozen historical observations',async t=>{
  const {state,request,connect,call}=fixture(t)
  await connect()
  for (const decision of ['follow','pass']) {
    state.prices={bitcoin:100,solana:50}
    const {call:entry}=await call(decision)
    state.time+=HOUR+750_000
    state.prices={bitcoin:120,solana:55}
    const {calls:[result]}=await request('/calls')
    assert.deepEqual(state.calls.slice(-2),[entry.dueAt,entry.dueAt])
    assert.equal(result.status,'resolved')
    assert.equal(result.correct,decision==='follow')
    assert.ok(Math.abs(result.edgePct-10)<1e-6)
    state.prices.bitcoin=0
    assert.deepEqual((await request('/calls')).calls[0],result)
  }
})

test('no score for stale and missing observations, retry recovers, SOL benchmarks USD',async t=>{
  const {state,request,connect,call}=fixture(t)
  await connect()
  state.offset=-HOUR
  await assert.rejects(call(),{code:422})
  state.offset=0
  await call('follow',{type:'coin',id:'solana',name:'Solana',symbol:'SOL'})
  state.time+=HOUR
  state.prices.solana=null
  const unavailable=(await request('/calls')).calls[0]
  assert.equal(unavailable.status,'unavailable')
  assert.equal(unavailable.correct,null)
  state.time+=90_000
  state.prices.solana=60
  const recovered=(await request('/calls')).calls[0]
  assert.equal(recovered.benchmark,'USD')
  assert.equal(recovered.correct,true)
})

test('historical replay is unsigned, private and excluded from reputation',async t=>{
  const {request,connect}=fixture(t)
  const replay=await request('/calls/replay',{asset,decision:'follow'})
  assert.equal(replay.call.replay,true)
  assert.equal(replay.call.correct,null)
  assert.equal(replay.call.dueAt-replay.call.createdAt,HOUR)
  await connect()
  assert.deepEqual((await request('/calls')).calls,[])
})

test('token call keeps the same signed DEX pool across a change of market leader',async t=>{
  const {state,request,connect,call}=fixture(t)
  await connect()
  state.pool='first'
  const entry=await call('follow',{...asset,type:'token',network:'solana',address:'mint',pool:'ignored'})
  assert.match(entry.call.message,/Pool first/)
  state.time+=HOUR
  state.pool='second'
  await request('/calls')
  assert.deepEqual(state.pools,['first','first'])
})
