import test from 'node:test'
import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { feeAvailability, handle, normalize, rank, size, SOL, verifySigned } from './swap.mjs'

const require = createRequire(new URL('./swap-lib/package.json', import.meta.url))
const { Keypair, TransactionMessage, VersionedTransaction, SystemProgram } = require('@solana/web3.js')
const usdc = 'EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v'
const body = { inputMint:SOL, outputMint:usdc, amount:'0.1', slippageBps:50 }
const params = { ...body, amount:'99900000' }
const jup = { ...params, swapMode:'ExactIn', inAmount:params.amount, outAmount:'1000000',
  otherAmountThreshold:'995000', routePlan:[{}], priceImpactPct:'0.002' }
const ray = { success:true, data:{ ...params, swapType:'BaseIn', inputAmount:params.amount,
  outputAmount:'2000000', otherAmountThreshold:'1990000', routePlan:[{}], priceImpactPct:0.2 }}
const ctx = { method:'POST', path:'/swap/quote', body, actor:'device:test', wallet:'',
  fail(status,message){ throw Object.assign(Error(message),{status}) } }

test('integer fee stays inside the input amount, down to the last atomic unit',()=>{
  assert.deepEqual(size('0.1',9), {input:100000000n,fee:100000n,routed:99900000n})
  assert.deepEqual(size('0.001001',6), {input:1001n,fee:1n,routed:1000n})
  assert.equal(size('18446744073709551615',0).input, 18446744073709551615n)
  for (const invalid of ['1e6', '0', '0.000999', '0.0000001', '-10', '18446744073709551616', 1]) {
    assert.throws(()=>size(invalid,6))
  }
})

test('a bad mint, inflated threshold, slippage mismatch or wrong input cannot win',()=>{
  for (const mutation of [{inputMint:usdc},{outputMint:SOL},{inAmount:'100000000'},
    {slippageBps:51},{otherAmountThreshold:'1000001'},{otherAmountThreshold:'994999'},
    {outAmount:'0'},{routePlan:[]},{swapMode:'ExactOut'}]) {
    assert.throws(()=>normalize('Jupiter',{...jup,...mutation},params))
  }
})

test('rank by verified eligibility, then output and minimum. Impact units agree',()=>{
  const a=normalize('Jupiter',jup,params)
  const b=normalize('Raydium',ray,params)
  assert.equal(a.impact,b.impact)
  assert.equal(rank([a,b])[0],b)
  a.ready=true
  assert.equal(rank([b,a])[0],a)
  assert.equal(rank([{...b,output:a.output,ready:true,floor:994999n},a])[0],a)
})

test('preview compares identical reduced inputs, cannot submit and does not reveal transaction data',async t=>{
  t.mock.method(globalThis,'fetch',async url=>{
    const u = new URL(url)
    assert.equal(u.searchParams.get('amount'),params.amount)
    assert.equal(u.searchParams.get('slippageBps'),'50')
    return Response.json(u.host==='api.jup.ag'?jup:ray)
  })
  const r=await handle(ctx)
  assert.equal(r.routes.length,2)
  assert.equal(r.routes[0].provider,'Raydium')
  assert.equal(r.fee,'0.0001')
  assert.equal(r.routed,'0.0999')
  assert.equal(r.edge,'1')
  assert.equal(r.transaction,undefined)
  assert.ok(!JSON.stringify(r).includes('swapMode'))
  const request={...ctx,path:'/swap/submit',body:{token:r.token}}
  await assert.rejects(handle(request), {status:403})
  await assert.rejects(handle({...request,actor:'device:other'}),{status:409})
  const note=await handle({...request,path:'/swap/insight',ai:async (_,data)=>{
    assert.equal(data.routes[0].provider,'Raydium')
    assert.ok(!JSON.stringify(data).includes(r.token))
    return 'Test note'
  }})
  assert.equal(note.text,'Test note')
})

test('one unavailable provider is tolerated, no stale or invented quote on full failure',async t=>{
  const f=t.mock.method(globalThis,'fetch',async url=>url.includes('raydium')?Response.json(ray):new Response(null,{status:500}))
  assert.equal((await handle(ctx)).routes.length,1)
  f.mock.mockImplementation(async ()=>new Response(null,{status:500}))
  await assert.rejects(handle(ctx), {status:503})
  await assert.rejects(handle({...ctx,body:{...body,slippageBps:301}}), {status:400})
})

test('a signature must bind the reviewed message and authenticated payer',()=>{
  // Ephemeral offline fixture, random invalid blockhash. Never sent.
  const payer=Keypair.generate(),other=Keypair.generate()
  const blockhash=String(Keypair.generate().publicKey)
  function tx(n) {
    return new VersionedTransaction(new TransactionMessage({payerKey:payer.publicKey,recentBlockhash:blockhash,
      instructions:[SystemProgram.transfer({fromPubkey:payer.publicKey,toPubkey:other.publicKey,lamports:n})]
    }).compileToV0Message())
  }
  const message=tx(1),signed=tx(1)
  const encoded=()=>Buffer.from(signed.serialize()).toString('base64')
  assert.throws(()=>verifySigned(encoded(),message,String(payer.publicKey)))
  signed.sign([payer])
  assert.deepEqual(verifySigned(encoded(),message,String(payer.publicKey)),signed.serialize())
  assert.throws(()=>verifySigned(encoded(),tx(2),String(payer.publicKey)))
  assert.throws(()=>verifySigned(encoded(),message,String(other.publicKey)))
})

test('missing fee accounts never add a silent account-creation charge',async()=>{
  const {TOKEN_PROGRAM_ID}=require('@solana/spl-token')
  const connection={getAccountInfo:async()=>null,getMinimumBalanceForRentExemption:async()=>890880}
  const recipient=Keypair.generate().publicKey
  assert.match(await feeAvailability(connection,{mint:SOL},recipient,100000n),/inactive/)
  assert.equal(await feeAvailability(connection,{mint:SOL},recipient,890880n),'')
  assert.match(await feeAvailability(connection,{mint:usdc,program:TOKEN_PROGRAM_ID},recipient,1000n),/missing/)
})
