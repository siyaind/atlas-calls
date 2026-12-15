import test from 'node:test'
import assert from 'node:assert/strict'
import {createRequire} from 'node:module'
import {orcaImpact,orcaInstructions,orcaQuote,orcaProgram} from './orca.mjs'
import {SOL,USDC,net,rank} from './swap.mjs'
const require=createRequire(new URL('./swap-lib/package.json',import.meta.url))
const {PublicKey,Connection}=require('@solana/web3.js')
const {TOKEN_PROGRAM_ID:program}=require('@solana/spl-token')
const {BN}=require('@coral-xyz/anchor')

test('Orca compares raw atomic amounts in either direction, including fees',()=>{
 const price=2n<<64n
 assert.equal(orcaImpact(100n,399n,price,true),0.25)
 assert.equal(orcaImpact(400n,99n,price,false),1)
 assert.throws(()=>orcaImpact(400n,0n,price,false))
})
test('No matching pool is a missing route, never a zero quote',async()=>{
 const connection={getMultipleAccountsInfo:async keys=>keys.map(()=>null)}
 assert.equal(await orcaQuote(connection,{inputMint:SOL,outputMint:USDC,amount:'1000000',slippageBps:50}),null)
})
test('Orca swap embeds exact input and gross minimum when the fee is on output',()=>{
 const pk=n=>new PublicKey(Buffer.alloc(32,n))
 const input=pk(3),output=new PublicKey(USDC)
 const raw={pool:{whirlpoolAddress:pk(4),data:{tokenMintA:input,tokenMintB:output,tokenVaultA:pk(5),tokenVaultB:pk(6)}},
  q:{amount:new BN(100000),amountSpecifiedIsInput:true,aToB:true,sqrtPriceLimit:new BN(4295048016),
    tickArray0:pk(7),tickArray1:pk(8),tickArray2:pk(9),estimatedAmountOut:new BN(500000)}}
 const route=net({provider:'Orca',output:500000n,floor:497500n,hops:1,raw},true,0n)
 const c={connection:new Connection('https://localhost'),wallet:pk(10),from:{mint:String(input),program},to:{mint:USDC,program},
   feeOnOutput:true,fee:route.fee,routed:100000n}
 const ix=orcaInstructions(route,c).instructions.find(i=>String(i.programId)===orcaProgram())
 assert.equal(ix.data.readBigUInt64LE(8),100000n)
 assert.equal(ix.data.readBigUInt64LE(16),497500n)
 assert.equal(route.floor,497000n)
 assert.throws(()=>orcaInstructions(route,{...c,routed:99999n}))
 assert.throws(()=>orcaInstructions(route,{...c,to:{mint:SOL,program}}))
 assert.equal(rank([route,{provider:'Jupiter',ready:true,output:490000n}])[0].provider,'Jupiter')
})
