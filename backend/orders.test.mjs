import {createRequire} from 'node:module'
import {test} from 'node:test'
import assert from 'node:assert/strict'
import {DatabaseSync} from 'node:sqlite'
import {init,checkOrders,handle} from './orders.mjs'
import {claim,complete,planFor} from './swap-plans.mjs'
import {guardWritable,combine,net,base58,handle as swap,USDC,SOL} from './swap.mjs'

const draft={inputMint:SOL,outputMint:USDC,amount:'1',target:'49',slippageBps:50,cadence:0}
function create(){
 const db=new DatabaseSync(':memory:')
 init(db)
 return {db,device:'test',actor:'a',wallet:'',path:'/orders',method:'POST',body:draft,
   fail(status,message){throw Object.assign(new Error(message),{status})}}
}
const sources=(t,shared=false)=>t.mock.method(globalThis,'fetch',async url=>{
 const u=new URL(url)
 const request=Object.fromEntries(u.searchParams)
 const isHalf=request.amount==='499500000'
 const amount=isHalf?'25500000':'50000000'
 const minimum=isHalf?'25372500':'49750000'
 const common={inputMint:SOL,outputMint:USDC,slippageBps:50,otherAmountThreshold:minimum,priceImpactPct:'0'}
 return Response.json(u.host==='api.jup.ag'?
  {...common,swapMode:'ExactIn',inAmount:request.amount,outAmount:amount,routePlan:[{swapInfo:{ammKey:SOL}}]}:
  {success:true,data:{...common,swapType:'BaseIn',inputAmount:request.amount,outputAmount:amount,routePlan:[{poolId:shared?SOL:USDC}]}})
})

test('split wins only with disjoint venues, fees applied once, preview cannot execute',async t=>{
 const ctx=create()
 const provider=sources(t)
 const params={...ctx,path:'/swap/quote',body:{...draft,privateRelay:true,split:true}}
 const result=await swap(params)
 assert.equal(result.routes.length,3)
 assert.equal(result.routes[0].split,true)
 assert.equal(result.routes[0].output,'51')
 assert.equal(result.fee,'0.001')
 assert.equal(result.privateRelay,true)
 assert.equal(result.transaction,undefined)
 provider.mock.restore()
 sources(t,true)
 assert.equal((await swap(params)).routes.length,2)
 assert.equal(combine([],[],3n,50),undefined)
})
test('fee in quoted output reduces proceeds and minimum by the same fixed amount',()=>{
 const result=net({output:1001001n,floor:1000000n},true,500n)
 assert.equal(result.output,1000000n)
 assert.equal(result.floor,998999n)
 assert.equal(result.fee,1001n)
 assert.equal(net({output:999n,floor:900n},true,500n),null)
 assert.equal(base58([0,0,1]),'112')
 assert.equal(base58([255]),'5Q')
})
test('limit order validates ownership and target, fires once and can be cancelled',async t=>{
 const ctx=create()
 sources(t)
 const x=(await handle(ctx)).plans[0]
 assert.throws(()=>planFor({...ctx,device:'other'},x.id),{status:409})
 const reminders=await checkOrders(ctx)
 assert.equal(reminders.length,1)
 assert.equal(reminders[0].orderId,x.id)
 assert.equal((await checkOrders(ctx)).length,0)
 await assert.rejects(swap({...ctx,path:'/swap/quote',body:{plan:x.id,amount:'9999'}}),{status:409})
 const q=await swap({...ctx,path:'/swap/quote',body:{plan:x.id}})
 assert.equal(q.fee,'0.001')
 assert.equal((await handle({...ctx,body:{remove:x.id}})).plans.length,0)
 assert.throws(()=>claim(ctx,x),{status:409})
 const y=(await handle({...ctx,body:{...draft,target:'50'}})).plans[0]
 await assert.rejects(swap({...ctx,path:'/swap/quote',body:{plan:y.id}}),{status:409})
 assert.equal((await checkOrders(ctx)).length,0)
})
test('recurring orders require approval, reject duplicates and skip missed intervals',async()=>{
 const ctx=create()
 const cadence=86400000
 const x=(await handle({...ctx,body:{...draft,cadence}})).plans[0]
 assert.throws(()=>planFor(ctx,x.id),{status:409})
 ctx.db.prepare('UPDATE swap_plans SET due=?').run(Date.now()-2*cadence)
 assert.equal((await checkOrders(ctx)).length,1)
 assert.equal((await checkOrders(ctx)).length,0)
 const y=planFor(ctx,x.id)
 claim(ctx,y)
 assert.throws(()=>claim(ctx,y),{status:409})
 complete(ctx,y,'Confirmed','test')
 const next=(await handle({...ctx,method:'GET'})).plans[0]
 assert.equal(next.status,'Active')
 assert.equal(next.due-y.due,3*cadence)
 assert.throws(()=>planFor(ctx,x.id),{status:409})
})
test('malformed limits and cadences rejected',async()=>{
 const ctx=create()
 for(const patch of [{target:'-4'},{target:'0.00000001'},{cadence:5},{amount:'1e3'},{inputMint:USDC}]){
   await assert.rejects(handle({...ctx,body:{...draft,...patch}}),{status:400})
 }
})
test('bridge requests use no user address and return prices only for matching USDC mints',async t=>{
 const ctx=create()
 t.mock.method(globalThis,'fetch',async (url,opts)=>{
    const data=JSON.parse(opts.body)
    assert.equal(data.fromAddress,undefined)
    assert.equal(data.fromAmount,'99900000')
    const x={...data,fromToken:{address:USDC},toToken:{address:data.toTokenAddress,decimals:6},toAmount:'99000000',toAmountMin:'98000000',steps:[{tool:'test'}],transactionRequest:{secret:1}}
    return Response.json({routes:[x,{...x,fromToken:{address:SOL}}]})
 })
 const output=await handle({...ctx,path:'/swap/bridge',body:{amount:'100',chain:'Base'}})
 assert.equal(output.routes.length,1)
 assert.equal(output.routes[0].output,'99')
 assert.equal(output.routes[0].transactionRequest,undefined)
})

test('other wallet token authorities cannot be writable through a router',async()=>{
 const req=createRequire(new URL('./swap-lib/package.json',import.meta.url))
 const {PublicKey}=req('@solana/web3.js')
 const {TOKEN_PROGRAM_ID}=req('@solana/spl-token')
 const wallet=new PublicKey(SOL),mint=new PublicKey(USDC)
 const instructions=[{keys:[{pubkey:mint,isWritable:true}]}]
 const connection={getMultipleAccountsInfo:async()=>[{owner:TOKEN_PROGRAM_ID,data:Buffer.concat([mint.toBuffer(),wallet.toBuffer()])}]}
 await assert.rejects(guardWritable(connection,instructions,[wallet]),/Unrelated wallet/)
 await guardWritable(connection,instructions,[wallet,mint])
})

test('missing quotes leave reminders active and report partial checks',async t=>{
 const ctx=create()
 const [x]=(await handle(ctx)).plans
 t.mock.method(globalThis,'fetch',async()=>new Response(null,{status:503}))
 const events=await checkOrders(ctx)
 assert.equal(events.length,0)
 assert.equal(events.partial,true)
 claim(ctx,x,'test-id')
 complete(ctx,x,'Uncertain','test-id')
 const response=await handle({...ctx,body:{remove:x.id}})
 assert.equal(response.plans[0].status,'Uncertain')
})
