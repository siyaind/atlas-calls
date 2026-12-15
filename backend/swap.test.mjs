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
  assert.equal(r.chain,'solana-mainnet')
  assert.equal(r.inputMint,body.inputMint)
  assert.equal(r.outputMint,body.outputMint)
  assert.equal(r.amount,body.amount)
  assert.equal(r.feeMint,body.inputMint)
  assert.equal(r.feeBps,10)
  assert.equal(r.payer,undefined)
  assert.equal(r.planId,'')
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

test('a saved order cannot be silently substituted for different reviewed terms',async t=>{
  const saved={...body,id:'plan01',due:0}
  const db={prepare:()=>({get:()=>saved})}
  const f=t.mock.method(globalThis,'fetch',async()=>{throw Error('Unexpected network request')})
  for(const mutation of [{inputMint:usdc},{outputMint:SOL},{amount:'0.2'},{slippageBps:100}]){
    await assert.rejects(handle({...ctx,db,body:{...body,plan:saved.id,...mutation}}),{status:409})
  }
  assert.equal(f.mock.callCount(),0)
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

test('Android preview skips persisted proposals even when adaptive is requested',async t=>{
  t.mock.method(globalThis,'fetch',async url=>Response.json(String(url).includes('raydium')?ray:jup))
  const result=await handle({...ctx,body:{...body,adaptive:true,preview:true}})
  assert.equal(result.transaction,undefined)
  assert.equal(result.token,undefined)
  assert.match(result.reason,/preview/i)
  assert.ok(result.routes.every(row=>!row.verified&&!row.forecast))
})

test('readiness shows the fee side and requires wallet simulation before adaptive use',async()=>{
  const q={inputMint:String(Keypair.generate().publicKey),outputMint:usdc}
  const result=await handle({...ctx,method:'GET',path:'/swap/readiness',q})
  assert.equal(result.feeBps,10)
  assert.equal(result.feeOnOutput,true)
  assert.equal(result.adaptive,false)
  assert.match(result.reason,/preview/i)
  await assert.rejects(handle({...ctx,method:'GET',path:'/swap/readiness',q:{inputMint:usdc,outputMint:usdc}}),{status:400})
})

test('receipt reconciliation requires exact public transaction ids and no missing or processed result is final',async()=>{
  const {base58,receiptStatus}=await import('./swap.mjs')
  const signatures=[1,2,3,4].map(last=>base58(Buffer.alloc(64,last)))
  const call={...ctx,body:{signatures}}
  const rpc={getSignatureStatuses:async(ids,options)=>{
    assert.deepEqual(ids,signatures)
    assert.equal(options.searchTransactionHistory,true)
    return {value:[null,{confirmationStatus:'processed',err:{}},{confirmationStatus:'confirmed',err:null},{confirmationStatus:'finalized',err:{}}]}
  }}
  const {receipts}=await receiptStatus(call,rpc)
  assert.deepEqual(receipts.map(r=>r.signature),signatures)
  assert.deepEqual(receipts.map(r=>r.status),['Unknown','Submitted','Confirmed','Failed'])
  for(const bad of [[],['invalid'],[signatures[0],signatures[0]],['1'.repeat(64)],['x'.repeat(88)],Array(21).fill(signatures[0])]){
    await assert.rejects(receiptStatus({...call,body:{signatures:bad}},rpc),{status:400})
  }
  await assert.rejects(receiptStatus(call,{getSignatureStatuses:async()=>{throw Error('No RPC')}}),{status:503})
})

test('settlement shows actual net proceeds, network charge and deposit only from signed chain data',async()=>{
  const {receiptAmounts}=await import('./swap.mjs')
  const payer=String(Keypair.generate().publicKey)
  const balance=(owner,mint,amount)=>({accountIndex:1,owner,mint,uiTokenAmount:{amount,decimals:6}})
  const tx={
    transaction:{signatures:['sig'],message:{staticAccountKeys:[payer]}},
    meta:{err:null,fee:5000,preBalances:[1e9,0],postBalances:[1099995000,2039280],
      preTokenBalances:[],postTokenBalances:[balance(payer,usdc,'1850200'),balance(usdc,usdc,'999999999')]}
  }
  assert.deepEqual(receiptAmounts(tx,'sig',usdc),{received:'1.8502',networkSOL:'0.000005',depositSOL:'0.00203928'})
  assert.deepEqual(receiptAmounts(tx,'sig',SOL),{received:'0.1',networkSOL:'0.000005',depositSOL:'0'})
  assert.deepEqual(receiptAmounts(tx,'wrong',SOL),{})
  tx.meta.err={InstructionError:0}
  assert.deepEqual(receiptAmounts(tx,'sig',usdc),{networkSOL:'0.000005'})
  tx.meta.err=null
  tx.meta.preTokenBalances=[balance(payer,usdc,'1000000')]
  tx.meta.preBalances[1]=2039280
  assert.deepEqual(receiptAmounts(tx,'sig',usdc),{received:'0.8502',networkSOL:'0.000005',depositSOL:'0'})
})
